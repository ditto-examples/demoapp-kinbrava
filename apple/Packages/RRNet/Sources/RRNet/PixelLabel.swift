import SpriteKit
#if canImport(UIKit)
import UIKit
private typealias PlatformFont = UIFont
#else
import AppKit
private typealias PlatformFont = NSFont
#endif

/// A SpriteKit label in Pixelify Sans with no ligatures (Pixelify draws "fi", "fl", "ff" as an "A"; the SwiftUI
/// screens turn them off with `pixelText()`, see `PixelFont`). It is an `SKLabelNode` the callers use as before: every
/// change to `text`, `fontName`, `fontSize` or `fontColor` redraws the text as `attributedText` with that font and
/// colour and `.ligature: 0` (`attributedText` ignores `fontColor`, so the colour goes into the attributes).
final class PixelLabel: SKLabelNode {
    /// True while `attributedText` is being set, in case SpriteKit writes `text` back from it.
    private var restyling = false

    // `RaidScene.render()` assigns text and colour to every label each frame: only a real change redraws.
    #if DEBUG
    /// Tests only (`DuelSceneTests`): every assignment of `text` or `fontColor` from outside, changed or not.
    nonisolated(unsafe) static var assignments = 0
    #endif

    override var text: String? { didSet { countAssignment(); if text != oldValue { restyle() } } }
    override var fontName: String? { didSet { if fontName != oldValue { restyle() } } }
    override var fontSize: CGFloat { didSet { if fontSize != oldValue { restyle() } } }
    override var fontColor: SKColor? { didSet { countAssignment(); if fontColor != oldValue { restyle() } } }

    private func countAssignment() {
        #if DEBUG
        if !restyling { Self.assignments += 1 }
        #endif
    }

    private func restyle() {
        guard !restyling else { return }
        restyling = true
        defer { restyling = false }
        guard let text, !text.isEmpty else {
            attributedText = nil
            return
        }
        let font = fontName.flatMap { PlatformFont(name: $0, size: fontSize) } ?? PlatformFont.systemFont(ofSize: fontSize)
        attributedText = NSAttributedString(string: text, attributes: [
            .font: font, .foregroundColor: fontColor ?? .white, .ligature: 0,
        ])
    }
}
