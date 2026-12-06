import SpriteKit
import SwiftUI
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

/// The duel's `SKView` (plan 2026-12-04 Task 9): it keeps its `DuelScene`, which follows the view's size (`resizeFill`).
/// The scene puts the duel's accessibility elements on it (`DuelAccessibility`, decision 8: one path for iOS and macOS,
/// from the scene's node frames).
final class DuelSKView: SKView {
    var duelScene: DuelScene? { scene as? DuelScene }

    /// The duel's elements (`DuelAccessibility`). SKView answers VoiceOver with the scene's nodes by default (every
    /// label and sprite as its own element, with no actions); once the duel's elements are set, they are the view's
    /// whole accessibility content.
    private var duelElements: [Any]?

    #if canImport(UIKit)
    override var accessibilityElements: [Any]? {
        get { duelElements ?? super.accessibilityElements }
        set { duelElements = newValue }
    }
    #else
    override func accessibilityChildren() -> [Any]? { duelElements ?? super.accessibilityChildren() }
    override func setAccessibilityChildren(_ children: [Any]?) { duelElements = children }
    #endif
    #if os(macOS)
    /// A click in a window that isn't key still picks or drags a card (the first click isn't spent activating the window).
    override func acceptsFirstMouse(for event: NSEvent?) -> Bool { true }

    private var resignKey: NSObjectProtocol?

    /// The window losing key status takes the mouse-up with it: the press is cancelled (no cast, the aim ends), so an aim
    /// never sticks (Task 9 leftover).
    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        if let resignKey { NotificationCenter.default.removeObserver(resignKey) }
        resignKey = nil
        guard let window else { return }
        resignKey = NotificationCenter.default.addObserver(forName: NSWindow.didResignKeyNotification, object: window, queue: .main) {
            [weak self] _ in
            MainActor.assumeIsolated { self?.duelScene?.cancelPress() }
        }
    }

    deinit {
        if let resignKey { NotificationCenter.default.removeObserver(resignKey) }
    }
    #endif
}

/// The duel screen as SpriteKit, at the three places that show a duel (the Arena, a tournament fight, a watched match):
/// a `DuelScene` in an `SKView` (as `MeshGraphView`). The scene caps its own text (1.3, the Message card 1.15), so the call
/// sites no longer cap Dynamic Type. Touch on iOS and iPadOS, the mouse on macOS.
struct DuelSceneView {
    let model: any DuelModel
    let table: TableClient
    let layout: PlayerLayout
    let tablet: Bool
    var watchRow: String? = nil

    @MainActor
    private func makeView() -> DuelSKView {
        let v = DuelSKView()
        v.ignoresSiblingOrder = true
        v.allowsTransparency = true
        v.preferredFramesPerSecond = 60
        let scene = DuelScene(model: model, table: table, tablet: tablet, watchRow: watchRow)
        scene.playerLayout = layout
        v.presentScene(scene)
        return v
    }

    /// Hands the call site's values to the scene; a changed layout or text scale lays it out again (and so ends a drag).
    @MainActor
    private func update(_ v: DuelSKView, fontScale: CGFloat) {
        guard let scene = v.duelScene else { return }
        if scene.model !== model { scene.model = model }
        if scene.table !== table { scene.table = table }
        scene.watchRow = watchRow
        scene.tablet = tablet
        scene.playerLayout = layout
        scene.set(fontScale: fontScale)
    }
}

#if canImport(UIKit)
extension DuelSceneView: UIViewRepresentable {
    func makeUIView(context: Context) -> DuelSKView {
        let v = makeView()
        v.isMultipleTouchEnabled = false
        return v
    }

    func updateUIView(_ v: DuelSKView, context: Context) {
        // The text scale from the trait collection at the screen's Dynamic Type size (body, as `.px(size:)` scales).
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(context.environment.dynamicTypeSize))
        update(v, fontScale: UIFontMetrics.default.scaledValue(for: 1, compatibleWith: traits))
    }
}
#else
extension DuelSceneView: NSViewRepresentable {
    func makeNSView(context: Context) -> DuelSKView { makeView() }

    /// macOS has no Dynamic Type: the text scale is 1.
    func updateNSView(_ v: DuelSKView, context: Context) { update(v, fontScale: 1) }
}
#endif
