import SwiftUI

/// The host's Main screen (after the launch splash), like the player's `MainMenuView`: the server title and emblem, the
/// menu (`HostMenuItem`) and the Powered by Ditto footer with the server's version. RAID and PVP TOURNAMENT open the
/// host's table screen (`HostLobbyView`'s split view) in that mode; the others open their screen over the menu.
/// A window wider than tall puts the brand on the left and the menu on the right.
public enum HostMenuItem: String, CaseIterable, Sendable {
    case tutorial, raid, tournament, claim, leaderboard, settings, presence

    public var title: String {
        switch self {
        case .tutorial: return "TUTORIAL"
        case .raid: return "RAID"
        case .tournament: return "PVP TOURNAMENT"
        case .claim: return "CLAIM"
        case .leaderboard: return "LEADERBOARD"
        case .settings: return "SETTINGS"
        case .presence: return "PRESENCE VIEWER"
        }
    }

    /// The pixel art (art/icons); `symbol` stands in where there is none.
    var icon: String {
        switch self {
        case .tutorial: return "menu_demo"
        case .raid: return "mode_raid"
        case .tournament: return "menu_tournament"
        case .claim: return "tourney_champion"
        case .leaderboard: return "menu_leaderboards"
        case .settings: return "cog"
        case .presence: return "presence"
        }
    }

    var symbol: String {
        switch self {
        case .claim: return "qrcode.viewfinder"
        default: return "circle"
        }
    }

    /// TUTORIAL is shown but does nothing yet.
    public var opens: Bool { self != .tutorial }
}

/// The host app's name on the splash, the menu and the table screen's sidebar.
enum HostBrand {
    static let title = "KinBrava Mesh Server"
}

struct HostMenuView: View {
    let showTournament: Bool
    let onPick: (HostMenuItem) -> Void

    private var items: [HostMenuItem] { HostMenuItem.allCases.filter { showTournament || $0 != .tournament } }

    var body: some View {
        GeometryReader { geo in
            if geo.size.width > geo.size.height {
                HStack(spacing: 32) {
                    VStack(spacing: 18) { brand(emblem: min(220, geo.size.height * 0.4)); PoweredByDitto(version: true) }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    ScrollView { buttons.padding(.vertical, 24).frame(maxWidth: .infinity, minHeight: geo.size.height) }
                        .scrollBounceBehavior(.basedOnSize)
                        .frame(maxWidth: .infinity)
                }
                .padding(.horizontal, 24)
            } else {
                ScrollView {
                    VStack(spacing: 16) {
                        brand(emblem: min(210, geo.size.width * 0.4))
                        buttons
                        PoweredByDitto(version: true).padding(.top, 8)
                    }
                    .padding(.vertical, 24)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
        .background { MainMenuBackground() }
    }

    private func brand(emblem: CGFloat) -> some View {
        VStack(spacing: 0) {
            Text(HostBrand.title).font(.px(size: 34, .heavy)).foregroundStyle(Palette.gold)
                .multilineTextAlignment(.center).minimumScaleFactor(0.6)
            if let art = UIArt.branding("emblem") {
                // The emblem PNG has ~11% transparent margin top and bottom; pull the neighbours in.
                Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                    .frame(width: emblem).padding(.vertical, -emblem * 0.07)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(HostBrand.title)
        .accessibilityAddTraits(.isHeader)
    }

    private var buttons: some View {
        VStack(spacing: 10) {
            ForEach(items, id: \.self) { item in
                HostMenuButton(item: item) { onPick(item) }
                    .accessibilityHint(item.opens ? "" : "Not available yet")
            }
        }
        .frame(maxWidth: 380)
    }
}

/// One menu button: the pixel button frame, the item's art (or its symbol), the title in gold. Clicks `ui.tap` on release.
private struct HostMenuButton: View {
    let item: HostMenuItem
    let action: () -> Void

    var body: some View {
        Button(action: Tap.sound(action)) {
            HStack(spacing: 14) {
                Group {
                    if let art = UIArt.icon(item.icon) {
                        Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                    } else {
                        Image(systemName: item.symbol).resizable().scaledToFit().foregroundStyle(Palette.gold).padding(4)
                    }
                }
                .frame(width: 40, height: 40)
                Text(item.title).font(.px(size: 20, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                    .foregroundStyle(Palette.gold)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 22).padding(.vertical, 10)
            .frame(maxWidth: .infinity)
            .background { FramePanel("button_frame", pixelScale: 0.4) }
            .opacity(item.opens ? 1 : 0.7)
            .contentShape(Rectangle())
        }
        .buttonStyle(HostMenuPress())
    }
}

private struct HostMenuPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.97 : 1)
            .animation(.easeOut(duration: 0.1), value: configuration.isPressed)
    }
}

/// "Powered by" and the Ditto logo; with `version`, the server's version and build under it (the app's Info.plist).
struct PoweredByDitto: View {
    var version = false

    static var versionLine: String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "Server v\(short) (build \(build))"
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
            if version {
                Text(Self.versionLine).font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Powered by Ditto" + (version ? ". \(Self.versionLine)" : ""))
    }
}
