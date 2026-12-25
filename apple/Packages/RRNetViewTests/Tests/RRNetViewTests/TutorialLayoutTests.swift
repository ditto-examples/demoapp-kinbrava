#if os(macOS)
import AppKit
import SwiftUI
import Testing
@testable import RRNet

@MainActor
struct TutorialLayoutTests {
    @Test func shorterCardsFillTheRowUpToTheTallestCard() throws {
        let grid = TutorialCardGrid(columns: 3, spacing: 10) {
            ForEach([20, 80, 40], id: \.self) { height in
                Color.clear.frame(height: CGFloat(height))
                    .frame(maxHeight: .infinity, alignment: .top)
                    .background(Color.black)
            }
        }
        let renderer = ImageRenderer(content: grid.frame(width: 320))
        let image = NSBitmapImageRep(cgImage: try #require(renderer.cgImage))
        #expect(image.pixelsHigh == 80)
        for x in [50, 160, 270] {
            #expect(image.colorAt(x: x, y: 79)?.alphaComponent == 1)
        }
        #expect(image.colorAt(x: 105, y: 79)?.alphaComponent == 0)
    }

    @Test func tutorialsFillTheProposedWindow() {
        let host = NSHostingController(rootView: HostTutorialView {})
        let player = NSHostingController(rootView: TutorialView {})
        for size in [CGSize(width: 540, height: 500), CGSize(width: 820, height: 1180),
                     CGSize(width: 1210, height: 834), CGSize(width: 1728, height: 1050)] {
            #expect(host.sizeThatFits(in: size) == size)
            #expect(player.sizeThatFits(in: size) == size)
        }
    }

    @Test func windowWidthAndTextSizeDetermineHowMuchFits() {
        let narrow = HostTutorialLayout(width: 520, height: 620, largeText: false)
        #expect(!narrow.sidebar && narrow.columns == 1)
        let portrait = HostTutorialLayout(width: 820, height: 1180, largeText: false)
        #expect(portrait.topicBar && portrait.columns == 2)
        let landscape = HostTutorialLayout(width: 1210, height: 834, largeText: false)
        #expect(landscape.sidebar && landscape.columns == 2)
        let desktop = HostTutorialLayout(width: 1728, height: 1050, largeText: false)
        #expect(desktop.sidebar && desktop.columns == 3)
        #expect(!HostTutorialLayout(width: 820, height: 340, largeText: false).showsTopics)
        let accessible = HostTutorialLayout(width: 820, height: 1180, largeText: true)
        #expect(!accessible.showsTopics && accessible.columns == 1)
    }
}
#endif
