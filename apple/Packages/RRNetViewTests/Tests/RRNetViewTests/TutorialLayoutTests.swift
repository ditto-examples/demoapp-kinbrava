#if os(macOS)
import AppKit
import SwiftUI
import Testing
@testable import RRNet

@MainActor
struct TutorialLayoutTests {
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
