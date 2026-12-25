import SwiftUI
import RRFormat

/// The player's Main screen, under the launch splash and after it: the Kinbrava Mesh wordmark, the emblem, the menu
/// (`MainMenu.Item`) and this device's code, in one centred column. A phone on its side puts the brand on the left and
/// the menu on the right. It scrolls when it doesn't fit. Settings and the Presence Viewer open only from here.
/// Each button carries its pixel art (`MainMenu.Item.icon`); the backdrop is `MainMenuBackground`.
/// Android twin: `MainMenuScreen` (MainMenuScreen.kt).
struct MainMenuView: View {
    let layout: PlayerLayout
    /// Tablets and Mac windows get the slightly larger art, as the splash does.
    let large: Bool
    let onPick: (MainMenu.Item) -> Void

    var body: some View {
        GeometryReader { geo in
            if layout.short {
                HStack(spacing: 24) {
                    VStack(spacing: 10) { brand(emblem: min(150, geo.size.height * 0.45)); footer }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    ScrollView { buttons.padding(.vertical, 4) }
                        .scrollBounceBehavior(.basedOnSize)
                        .frame(maxWidth: .infinity)
                }
            } else {
                ScrollView {
                    VStack(spacing: 14) {
                        // Leave room for the client version above the bottom safe area.
                        brand(emblem: large ? 210 : min(160, max(80, geo.size.height - 605)))
                        buttons
                        footer
                    }
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
    }

    /// "Kinbrava Mesh" (the wordmark lettering) over the emblem.
    private func brand(emblem: CGFloat) -> some View {
        VStack(spacing: 0) {
            if let wordmark = UIArt.branding("wordmark-stacked") {
                Image(decorative: wordmark, scale: 1).resizable().interpolation(.none).scaledToFit()
                    .frame(width: large ? 230 : 190)
                    .shadow(color: Color.black.opacity(0.9), radius: 0, y: 3)
            } else {
                Text("Kinbrava Mesh").font(.px(size: 30, .heavy)).foregroundStyle(Palette.gold)
            }
            if let art = UIArt.branding("emblem") {
                // The emblem PNG has ~11% transparent margin top and bottom; pull the neighbours in.
                Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                    .frame(width: emblem).padding(.vertical, -emblem * 0.07)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Kinbrava Mesh")
        .accessibilityAddTraits(.isHeader)
    }

    private var buttons: some View {
        VStack(spacing: 8) {
            ForEach(MainMenu.Item.allCases, id: \.self) { item in
                MenuButton(title: item.title, icon: item.icon) { onPick(item) }
                    .accessibilityHint(item.opens ? "" : "Not available yet")
            }
        }
        .frame(maxWidth: 340)
    }

    private var footer: some View {
        VStack(spacing: 10) {
            // Tells devices apart in the mesh graph until a hero joins a lobby.
            Text("DEVICE CODE · #\(DeviceCode.current)").font(.px(.callout, .bold)).foregroundStyle(Palette.muted)
                .accessibilityLabel("This device's code: \(DeviceCode.current.map(String.init).joined(separator: " "))")
            PoweredByDitto(role: .client)
        }
    }
}

/// One Main screen button: the pixel button frame, full width, a little shorter than `PixelButton` so all seven fit a phone.
private struct MenuButton: View {
    let title: String
    let icon: String
    let action: () -> Void

    var body: some View {
        Button(action: Tap.sound(action)) {
            HStack(spacing: 12) {
                // The art's slot is kept when the image is missing, so the titles stay in one column.
                Group {
                    if let art = UIArt.icon(icon) {
                        Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                    } else {
                        Color.clear
                    }
                }
                .frame(width: 38, height: 38)
                Text(title).font(.px(size: 18, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                    .foregroundStyle(Palette.gold)
                Spacer(minLength: 0)
            }
                .padding(.horizontal, 22).padding(.vertical, 9)
                .frame(maxWidth: .infinity)
                .background { FramePanel("button_frame", pixelScale: 0.4) }
                .contentShape(Rectangle())
        }
        .buttonStyle(MenuPress())
    }
}

private struct MenuPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.97 : 1)
            .animation(.easeOut(duration: 0.1), value: configuration.isPressed)
    }
}

/// The Main screen's backdrop: the menu art (art/menu, `background_menu`) filling the window under a dark scrim so the
/// gold buttons and the brand read; the splash's navy glow when the art isn't installed. Opaque, edge to edge.
struct MainMenuBackground: View {
    var body: some View {
        GeometryReader { geo in
            ZStack {
                Palette.background
                if let art = BackgroundArt.cgImage(wing: "menu") {
                    CastleBackdrop(art: art)
                        .frame(width: geo.size.width, height: geo.size.height, alignment: .top).clipped()
                    LinearGradient(colors: [.black.opacity(0.32), .black.opacity(0.55), .black.opacity(0.78)], startPoint: .top, endPoint: .bottom)
                } else {
                    RadialGradient(stops: [.init(color: Color(red: 0x14 / 255, green: 0x21 / 255, blue: 0x3D / 255), location: 0),
                                           .init(color: Color(red: 0x07 / 255, green: 0x0B / 255, blue: 0x14 / 255), location: 0.55),
                                           .init(color: .black, location: 1)],
                                   center: UnitPoint(x: 0.5, y: 0.45), startRadius: 0,
                                   endRadius: max(geo.size.width, geo.size.height) * 0.75)
                }
            }
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
    }
}

/// Scope the clock to the illustration. Menu controls, focus and scrolling never tick.
private struct CastleBackdrop: View {
    let art: CGImage
    @Environment(\.scenePhase) private var phase
    @State private var animation: MenuAnimation?
    @State private var motion: MotionPreference?
    @State private var reduced = true

    var body: some View {
        Group {
            if let animation, !reduced, phase == .active {
                TimelineView(.animation(minimumInterval: MenuAnimation.interval)) { _ in
                    picture(animation.frame(seconds: ProcessInfo.processInfo.systemUptime) ?? art)
                }
            } else {
                picture(art)
            }
        }
        .onAppear {
            let preference = MotionPreference()
            reduced = preference.reduced
            preference.onChange = { [binding = $reduced] in binding.wrappedValue = $0 }
            motion = preference
            animation = MenuAnimation(art: art)
        }
        .onDisappear {
            motion?.onChange = nil
            motion = nil
            animation = nil
        }
    }

    private func picture(_ image: CGImage) -> some View {
        Image(decorative: image, scale: 1).resizable().interpolation(.none).scaledToFill()
    }
}
