import SwiftUI

/// Shared by the host and player menus. Spoken text stays available for image lettering.
struct GameBrand: View {
    var body: some View {
        HStack(spacing: 4) {
            if let emblem = UIArt.branding("emblem") {
                Image(decorative: emblem, scale: 1).resizable().interpolation(.none)
                    .scaledToFit().frame(width: 30, height: 36)
            }
            if let wordmark = UIArt.branding("wordmark-stacked") {
                Image(decorative: wordmark, scale: 1).resizable().interpolation(.none)
                    .scaledToFit().frame(width: 100, height: 36)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Kinbrava Mesh")
    }
}

struct DittoCredit: View {
    var body: some View {
        HStack(spacing: 8) {
            Text("Build with", bundle: .module).font(.px(.caption))
            if let logo = UIArt.branding("ditto-white") {
                Image(decorative: logo, scale: 1).resizable().scaledToFit()
                    .frame(width: 66, height: 18)
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Build with Ditto")
    }
}
