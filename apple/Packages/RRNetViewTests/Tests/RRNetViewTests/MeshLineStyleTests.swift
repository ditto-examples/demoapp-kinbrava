import Testing
@testable import RRNet

/// Every link type has its own shape, so the mesh graph reads without colour. The Cocos player
/// draws the same patterns (android/core ConnectionStyles.kt, PresenceGraphTest).
struct MeshLineStyleTests {
    @Test func everyTransportHasItsOwnShape() {
        #expect(MeshColors.dash(.lan) == [])                       // solid
        #expect(MeshColors.dash(.bluetooth) == [0, 6])             // dotted
        #expect(MeshColors.dash(.p2pWiFi) == [10, 7])              // dashed
        #expect(MeshColors.dash(.webSocket) == [12, 6, 0, 6])      // dash-dot
        #expect(MeshColors.dash(.multicast) == [12, 6, 0, 5, 0, 6]) // dash-dot-dot
        #expect(MeshColors.dash(.cloud) == [20, 8])                // long dash + circles
        #expect(MeshColors.dash(.other) == [4, 6])                 // short dash
    }

    /// Round caps of a 2-wide line eat 2 of every gap: each gap must still leave a visible space.
    @Test func gapsSurviveRoundCaps() {
        for type in MeshLinkType.allCases {
            let dash = MeshColors.dash(type)
            for (i, length) in dash.enumerated() where i % 2 == 1 { #expect(length - 2 >= 3, "\(type)") }
        }
    }
}
