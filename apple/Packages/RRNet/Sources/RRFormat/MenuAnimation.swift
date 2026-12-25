import CoreGraphics
import RRFx

/// Keep the decoded castle while the menu is on screen. Core Graphics snapshots
/// each frame so SwiftUI can finish displaying it while the next one is drawn.
public final class MenuAnimation {
    public static let interval = 1.0 / Double(RRFX_MENU_FPS)
    private let source: CGContext
    private let destination: CGContext

    public init?(art: CGImage) {
        guard art.width == Int(RRFX_MENU_WIDTH), art.height == Int(RRFX_MENU_HEIGHT) else { return nil }
        func bitmap() -> CGContext? {
            CGContext(data: nil, width: art.width, height: art.height, bitsPerComponent: 8,
                      bytesPerRow: art.width * 4, space: CGColorSpaceCreateDeviceRGB(),
                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        }
        guard let input = bitmap(), let output = bitmap() else { return nil }
        input.draw(art, in: CGRect(x: 0, y: 0, width: art.width, height: art.height))
        source = input
        destination = output
    }

    public func frame(seconds: Double) -> CGImage? {
        guard let input = source.data, let output = destination.data else { return nil }
        rrfx_menu_frame(input.assumingMemoryBound(to: UInt8.self), output.assumingMemoryBound(to: UInt8.self), seconds)
        return destination.makeImage()
    }
}
