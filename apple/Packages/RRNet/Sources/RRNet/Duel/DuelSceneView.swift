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
    /// A `DuelRenderView` draws the scene (`attachRenderer`): the view's own loop must stay paused. SpriteKit pauses and
    /// unpauses an SKView itself when the app resigns or becomes active; while a renderer is attached, an unpause is
    /// refused here, so the scene is never updated or drawn twice.
    var rendererAttached = false {
        didSet { if rendererAttached { isPaused = true } }
    }

    override var isPaused: Bool {
        get { super.isPaused }
        set { super.isPaused = rendererAttached || newValue }
    }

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
        v.allowsTransparency = false // the scene paints the screen's colour itself (`DuelScene.init`)
        v.preferredFramesPerSecond = 60
        let scene = DuelScene(model: model, table: table, tablet: tablet, watchRow: watchRow)
        scene.playerLayout = layout
        v.presentScene(scene)
        #if canImport(UIKit)
        v.attachRenderer()
        #endif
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
import MetalKit

/// Draws the duel on iOS and iPadOS: SpriteKit's `SKRenderer` into an opaque `MTKView` over the `DuelSKView`. The `SKView`
/// itself (paused, `rendererAttached`) still presents the scene, so touches, `convert(_:from:)` and the duel's
/// accessibility elements work as before; this view only updates and draws the scene, and lets touches through. It draws
/// at 60 fps, or 30 at the reduced effects level (GRAPHICS, Low Power Mode, heat, Reduce Motion) except while a card is
/// held (`DuelScene.wantsFullFrameRate`); it stops while off screen or in the background.
///
/// Why: since iOS 26 an `SKView` paces its frames below 60 on some phones whatever it draws (Apple FB20287404, developer
/// forums threads 800952 and 816719). On the iPhone 11 (iOS 27.2.1) our duel ran at 40–46 fps in the `SKView` and an
/// empty scene with one pixel changing each frame at 45–51; the same scene through `SKRenderer` holds 59–60. macOS
/// keeps the plain `SKView`.
final class DuelRenderView: UIView, MTKViewDelegate {
    private let mtk: MTKView
    private let renderer: SKRenderer
    private let queue: MTLCommandQueue
    private weak var scene: SKScene?
    private var backgrounded = false
    private var tokens: [NSObjectProtocol] = []

    /// Nil when the device has no Metal (the caller then leaves the `SKView` drawing).
    init?(scene: SKScene) {
        guard let device = MTLCreateSystemDefaultDevice(), let queue = device.makeCommandQueue() else { return nil }
        mtk = MTKView(frame: .zero, device: device)
        renderer = SKRenderer(device: device)
        self.queue = queue
        self.scene = scene
        super.init(frame: .zero)
        renderer.scene = scene
        renderer.ignoresSiblingOrder = true
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        accessibilityElementsHidden = true
        mtk.isUserInteractionEnabled = false
        mtk.preferredFramesPerSecond = 60
        mtk.colorPixelFormat = .bgra8Unorm
        // The same sRGB colour as the SwiftUI `ArenaBackground` around the duel, so no seam shows at its edges.
        (mtk.layer as? CAMetalLayer)?.colorspace = CGColorSpace(name: CGColorSpace.sRGB)
        var r: CGFloat = 0x16 / 255, g: CGFloat = 0x16 / 255, b: CGFloat = 0x1a / 255, a: CGFloat = 1
        _ = UIColor(ArenaBackground.color).getRed(&r, green: &g, blue: &b, alpha: &a) // keeps the fallback when it fails
        mtk.clearColor = MTLClearColor(red: Double(r), green: Double(g), blue: Double(b), alpha: 1)
        mtk.isOpaque = true
        mtk.delegate = self
        mtk.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(mtk)
        let center = NotificationCenter.default
        tokens.append(center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.backgrounded = true; self?.updatePause() }
        })
        tokens.append(center.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.backgrounded = false; self?.updatePause() }
        })
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    deinit { tokens.forEach { NotificationCenter.default.removeObserver($0) } }

    override func layoutSubviews() {
        super.layoutSubviews()
        mtk.frame = bounds
    }

    /// No drawing while off screen or in the background.
    override func didMoveToWindow() {
        super.didMoveToWindow()
        updatePause()
    }

    private func updatePause() { mtk.isPaused = window == nil || backgrounded }

    func mtkView(_ view: MTKView, drawableSizeWillChange size: CGSize) {}

    func draw(in view: MTKView) {
        guard let scene, let pass = view.currentRenderPassDescriptor, let drawable = view.currentDrawable,
              let commands = queue.makeCommandBuffer() else { return }
        // SpriteKit may pause the scene itself (resign / become active); the renderer's update needs it running.
        if scene.isPaused { scene.isPaused = false }
        let fps = (scene as? DuelScene)?.wantsFullFrameRate == false ? 30 : 60
        if view.preferredFramesPerSecond != fps { view.preferredFramesPerSecond = fps }
        renderer.update(atTime: CACurrentMediaTime())
        renderer.render(withViewport: CGRect(origin: .zero, size: view.drawableSize), commandBuffer: commands,
                        renderPassDescriptor: pass)
        commands.present(drawable)
        commands.commit()
    }
}

extension DuelSKView {
    /// Hands the frames to a `DuelRenderView` on top and pauses the `SKView`'s own loop (see `DuelRenderView`).
    func attachRenderer() {
        guard let scene, subviews.first(where: { $0 is DuelRenderView }) == nil, let r = DuelRenderView(scene: scene) else { return }
        r.frame = bounds
        r.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(r)
        rendererAttached = true // pauses the view's own loop, and keeps it paused
        scene.isPaused = false // pausing the view pauses its scene too; the renderer's `update(atTime:)` needs it running
    }
}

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
