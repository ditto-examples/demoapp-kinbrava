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

/// Each app displays its own bundle version below the shared Ditto credit.
struct PoweredByDitto: View {
    enum Role: String { case client = "Client", server = "Server" }
    let role: Role

    private var versionLine: String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(role.rawValue) v\(short) (build \(build))"
    }

    var body: some View {
        VStack(spacing: 4) {
            HStack(spacing: 8) {
                Text("Powered by", bundle: .module).font(.px(.caption))
                if let logo = UIArt.branding("ditto-white") {
                    Image(decorative: logo, scale: 1).resizable().scaledToFit()
                        .frame(width: 66, height: 18)
                } else {
                    Text("Ditto").font(.px(.caption, .bold))
                }
            }
            .foregroundStyle(.white)
            Text(versionLine).font(.px(.caption2)).foregroundStyle(Palette.muted)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Powered by Ditto. \(versionLine)")
    }
}
