import SpriteKit
import SwiftUI

/// The booth's live match as SpriteKit (plan 2026-12-04 Task 11): a `BoothDuelScene` in the duel's `SKView`
/// (`DuelSKView`, whose accessibility override makes the scene's elements the view's content). Each SwiftUI update hands
/// the scene the new values; the scene refreshes only what changed. The booth is watched from across the room, so its text
/// follows the booth's own scale (`BoothStyle.scale`), not Dynamic Type.
struct BoothDuelView {
    let input: BoothDuelScene.Input

    @MainActor
    private func makeView() -> DuelSKView {
        let v = DuelSKView()
        v.ignoresSiblingOrder = true
        v.allowsTransparency = true
        v.preferredFramesPerSecond = 30
        v.presentScene(BoothDuelScene(input: input))
        return v
    }

    @MainActor
    private func update(_ v: DuelSKView) {
        (v.scene as? BoothDuelScene)?.input = input
    }
}

#if canImport(UIKit)
extension BoothDuelView: UIViewRepresentable {
    func makeUIView(context: Context) -> DuelSKView { makeView() }
    func updateUIView(_ v: DuelSKView, context: Context) { update(v) }
}
#else
extension BoothDuelView: NSViewRepresentable {
    func makeNSView(context: Context) -> DuelSKView { makeView() }
    func updateNSView(_ v: DuelSKView, context: Context) { update(v) }
}
#endif
