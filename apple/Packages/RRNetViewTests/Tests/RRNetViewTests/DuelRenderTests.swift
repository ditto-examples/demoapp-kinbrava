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
    /// The arena's `SKCropNode` clips through `SKRenderer` into a pass with no stencil buffer, as `DuelRenderView`'s
    /// MTKView has (review item J, 2026-12-06): a 100×100 red square cropped to the left half of a 100×100 scene.
    @Test func cropClipsThroughTheRendererWithoutStencil() throws {
        let device = try #require(MTLCreateSystemDefaultDevice())
        let queue = try #require(device.makeCommandQueue())
        let scene = SKScene(size: CGSize(width: 100, height: 100))
        scene.backgroundColor = .black
        let crop = SKCropNode()
        let mask = SKSpriteNode(color: .white, size: CGSize(width: 50, height: 100))
        mask.anchorPoint = .zero
        crop.maskNode = mask
        let red = SKSpriteNode(color: .red, size: CGSize(width: 100, height: 100))
        red.anchorPoint = .zero
        crop.addChild(red)
        scene.addChild(crop)
        let renderer = SKRenderer(device: device)
        renderer.scene = scene
        func render(stencil: Bool) throws -> (left: UInt8, right: UInt8) {
            let desc = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .bgra8Unorm, width: 100, height: 100, mipmapped: false)
            desc.usage = [.renderTarget, .shaderRead]
            desc.storageMode = .shared
            let target = try #require(device.makeTexture(descriptor: desc))
            let pass = MTLRenderPassDescriptor()
            pass.colorAttachments[0].texture = target
            pass.colorAttachments[0].loadAction = .clear
            pass.colorAttachments[0].storeAction = .store
            pass.colorAttachments[0].clearColor = MTLClearColor(red: 0, green: 0, blue: 0, alpha: 1)
            if stencil {
                let sd = MTLTextureDescriptor.texture2DDescriptor(pixelFormat: .stencil8, width: 100, height: 100, mipmapped: false)
                sd.usage = .renderTarget
                sd.storageMode = .private
                pass.stencilAttachment.texture = device.makeTexture(descriptor: sd)
            }
            let commands = try #require(queue.makeCommandBuffer())
            renderer.update(atTime: 0)
            renderer.render(withViewport: CGRect(x: 0, y: 0, width: 100, height: 100), commandBuffer: commands, renderPassDescriptor: pass)
            commands.commit()
            commands.waitUntilCompleted()
            var px = [UInt8](repeating: 0, count: 100 * 100 * 4)
            target.getBytes(&px, bytesPerRow: 400, from: MTLRegionMake2D(0, 0, 100, 100), mipmapLevel: 0)
            let red = { (x: Int, y: Int) in px[(y * 100 + x) * 4 + 2] } // BGRA: index 2 is red
            return (red(25, 50), red(75, 50))
        }
        let without = try render(stencil: false)
        let with = try render(stencil: true)
        #expect(without.left > 200, "the kept half is red")
        #expect(without.right < 50, "the cropped half stays black without a stencil buffer")
        #expect(without == with, "the same picture as with one")
    }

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
