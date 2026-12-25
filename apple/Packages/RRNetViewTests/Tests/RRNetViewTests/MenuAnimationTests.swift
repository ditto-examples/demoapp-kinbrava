#if os(macOS)
import CoreGraphics
import Foundation
import RRFormat
import RRNet
import Testing

@MainActor
struct MenuAnimationTests {
    @Test func castleKeepsTheMoonAndMastAnchored() throws {
        let art = try #require(BackgroundArt.cgImage(wing: "menu"))
        let castle = try #require(MenuAnimation(art: art))
        let first = try #require(castle.frame(seconds: 0))
        let second = try #require(castle.frame(seconds: 1))
        #expect(first.width == 432 && first.height == 576)

        func pixels(_ frame: CGImage, _ region: CGRect) throws -> Data {
            let context = try #require(CGContext(data: nil, width: Int(region.width), height: Int(region.height),
                                                 bitsPerComponent: 8, bytesPerRow: Int(region.width) * 4,
                                                 space: CGColorSpaceCreateDeviceRGB(),
                                                 bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
            let crop = try #require(frame.cropping(to: region))
            context.draw(crop, in: CGRect(origin: .zero, size: region.size))
            return Data(bytes: try #require(context.data), count: context.bytesPerRow * context.height)
        }

        for region in [CGRect(x: 122, y: 40, width: 3, height: 26),
                       CGRect(x: 290, y: 50, width: 40, height: 30)] {
            let original = try pixels(art, region)
            #expect(try pixels(first, region) == original)
            #expect(try pixels(second, region) == original)
        }
        for region in [CGRect(x: 126, y: 45, width: 48, height: 20),
                       CGRect(x: 185, y: 97, width: 60, height: 30)] {
            let start = try pixels(first, region)
            #expect(try pixels(second, region) != start)
        }
    }
}
#endif
