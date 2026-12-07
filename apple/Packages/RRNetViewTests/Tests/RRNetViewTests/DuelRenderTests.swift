import Foundation
import RRFormat
import SpriteKit
import Testing
@testable import RRNet
#if canImport(UIKit)
import UIKit
#endif

/// GRAPHICS and the iOS renderer (adversarial review, 2026-12-06). The level in force follows the saved choice live
/// (`GraphicsSetting` → `MotionPreference`), on the Mac and iOS. On iOS the duel is drawn by `DuelRenderView`
/// (`SKRenderer`) over a `DuelSKView` that must stay paused, even when SpriteKit unpauses it on becoming active.
/// The iOS test runs on a simulator: `tools/rrnet-view-tests.sh --ios` (guide 02).
@MainActor
struct DuelRenderTests {
    /// A GRAPHICS choice of the test's own (`MotionPreference(choice:)`), so the process-wide choice other suites read
    /// never changes.
    final class Choice { var value: EffectsChoice = .full }

    @Test func levelFollowsTheGraphicsChoice() {
        let pick = Choice()
        let motion = MotionPreference(choice: { pick.value })
        var changes: [Bool] = []
        motion.onChange = { changes.append($0) }
        let systemReduced = GraphicsSetting.reduceMotion // Reduce Motion on this machine always reduces
        #expect(motion.reduced == systemReduced)
        pick.value = .reduced
        motion.update() // what `GraphicsSetting.changed` does in the app
        #expect(motion.reduced, "REDUCED is the reduced level at once")
        pick.value = .full
        motion.update()
        #expect(motion.reduced == systemReduced)
        if !systemReduced { #expect(changes == [true, false], "changes: \(changes)") }
    }

    @Test func reducedLevelDrawsAtThirtyExceptWhileHolding() {
        let scene = DuelScene(model: ArenaClient(), table: TableClient(), tablet: false)
        scene.effects.motion.override = true
        #expect(!scene.wantsFullFrameRate, "reduced: 30 fps")
        scene.effects.motion.override = false
        #expect(scene.wantsFullFrameRate, "full: 60 fps")
    }

    #if canImport(UIKit)
    @Test func iosDrawsThroughTheRendererAndTheViewStaysPaused() {
        let scene = DuelScene(model: ArenaClient(), table: TableClient(), tablet: false)
        let view = DuelSKView(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        view.presentScene(scene)
        view.attachRenderer()
        let renderers = view.subviews.compactMap { $0 as? DuelRenderView }
        #expect(renderers.count == 1)
        #expect(view.isPaused && !scene.isPaused)
        view.isPaused = false // what SpriteKit does when the app becomes active
        #expect(view.isPaused, "the SKView never runs its own loop while the renderer draws")
        view.attachRenderer()
        #expect(view.subviews.compactMap { $0 as? DuelRenderView }.count == 1, "attached once")
        // Touches and VoiceOver stay with the SKView and the scene.
        #expect(renderers.first?.isUserInteractionEnabled == false)
        #expect(renderers.first?.accessibilityElementsHidden == true)
        #expect(view.hitTest(CGPoint(x: 195, y: 600), with: nil) === view)
        // A new size reaches the scene (resizeFill) while the view is paused: rotation, a fold, an iPad window.
        view.frame = CGRect(x: 0, y: 0, width: 844, height: 390)
        view.layoutIfNeeded()
        #expect(scene.size == CGSize(width: 844, height: 390))
        #expect(renderers.first?.frame.size == CGSize(width: 844, height: 390))
    }
    #endif
}
