import SwiftUI

/// The branded splash over the first screen of each cold launch (host and player): the Kinbrava Mesh wordmark,
/// the emblem, "Powered by" and the Ditto logo, centred on a navy-to-black glow. It fades in, holds ~2 s, fades out;
/// a tap skips it. Twin of Android's `LaunchSplash.kt` (same sizes and colours). `RR_SPLASH=0` skips it (test runs).
public extension View {
    /// `title` (the host: "KinBrava Mesh Server") replaces the Kinbrava Mesh wordmark with that title in the pixel font.
    func launchSplash(title: String? = nil) -> some View { modifier(LaunchSplashModifier(title: title)) }
}

struct LaunchSplashModifier: ViewModifier {
    var title: String? = nil
    /// Once per process: a second macOS window or a scene rebuild doesn't show it again.
    nonisolated(unsafe) private static var shown = ProcessInfo.processInfo.environment["RR_SPLASH"] == "0"

    @State private var visible = !LaunchSplashModifier.shown
    /// The backdrop is opaque from the first frame (it follows the black launch screen, so the two read as one);
    /// only the art fades in. Leaving fades the whole splash out over the menu.
    @State private var art = 0.0
    @State private var opacity = 1.0

    func body(content: Content) -> some View {
        content.overlay {
            if visible {
                LaunchSplashView(artOpacity: art, title: title)
                    .opacity(opacity)
                    .onTapGesture { dismiss() }
                    .accessibilityAddTraits(.isButton)
                    .accessibilityHint(Text("Skips the intro", bundle: .module))
                    .accessibilityAction { dismiss() }
                    .task {
                        Self.shown = true
                        withAnimation(.easeOut(duration: 0.4)) { art = 1 }
                        try? await Task.sleep(for: .seconds(2.4))
                        dismiss()
                    }
                    .transition(.identity)
            }
        }
    }

    private func dismiss() {
        guard visible else { return }
        withAnimation(.easeIn(duration: 0.4)) { opacity = 0 } completion: { visible = false }
    }
}

struct LaunchSplashView: View {
    var artOpacity: Double = 1
    var title: String? = nil

    var body: some View {
        GeometryReader { geo in
            // Tablets (iPad host, Mac) get the slightly larger set.
            let large = min(geo.size.width, geo.size.height) >= 600
            let wordmark: CGFloat = large ? 230 : 190, emblem: CGFloat = large ? 250 : 230
            let ditto: CGFloat = large ? 120 : 100, gap: CGFloat = large ? 22 : 26
            ZStack {
                RadialGradient(stops: [.init(color: Color(red: 0x14 / 255, green: 0x21 / 255, blue: 0x3D / 255), location: 0),
                                       .init(color: Color(red: 0x07 / 255, green: 0x0B / 255, blue: 0x14 / 255), location: 0.55),
                                       .init(color: .black, location: 1)],
                               center: UnitPoint(x: 0.5, y: 0.45), startRadius: 0,
                               endRadius: max(geo.size.width, geo.size.height) * 0.75)
                VStack(spacing: 0) {
                    if let title {
                        Text(title).font(.px(size: large ? 40 : 30, .heavy)).foregroundStyle(Palette.gold)
                            .multilineTextAlignment(.center).minimumScaleFactor(0.6).padding(.horizontal, 16)
                            .padding(.bottom, gap * 0.6)
                    } else {
                        art("wordmark-stacked", width: wordmark, pixel: true)
                    }
                    // The emblem PNG has ~11% transparent margin top and bottom; pull the neighbours in.
                    art("emblem", width: emblem, pixel: true).padding(.vertical, -gap * 0.6)
                    Text("Powered by", bundle: .module)
                        .font(.px(size: large ? 17 : 15, .medium))
                        .tracking(0.5)
                        .foregroundStyle(Color(red: 0xC9 / 255, green: 0xCE / 255, blue: 0xD6 / 255))
                        .padding(.top, gap)
                    art("ditto-white", width: ditto, pixel: false).padding(.top, gap * 0.35)
                }
                .opacity(artOpacity)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(title.map { Text("\($0), powered by Ditto") } ?? Text("Kinbrava Mesh, powered by Ditto", bundle: .module))
                VStack {
                    Spacer()
                    Text("tap to skip", bundle: .module)
                        .font(.system(size: 11))
                        .foregroundStyle(Color(red: 0x55 / 255, green: 0x5C / 255, blue: 0x68 / 255))
                        .padding(.bottom, 14)
                        .opacity(artOpacity)
                        .accessibilityHidden(true)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .ignoresSafeArea()
        .contentShape(Rectangle())
    }

    @ViewBuilder private func art(_ id: String, width: CGFloat, pixel: Bool) -> some View {
        if let image = UIArt.branding(id) {
            Image(decorative: image, scale: 1).resizable().interpolation(pixel ? .none : .high)
                .scaledToFit().frame(width: width)
        }
    }
}
