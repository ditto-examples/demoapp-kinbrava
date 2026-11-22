import SwiftUI

/// Pixel-art cog (PixelLab `cog` icon) that opens System Configuration.
struct CogButton: View {
    /// The drawn size (the fight's one-line header: 22); the tap area stays at least 40 × 40.
    var drawn: CGFloat = 40
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Group {
                if let cg = UIArt.icon("cog") {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                } else {
                    Image(systemName: "gearshape.fill").font(.title2).foregroundStyle(Palette.gold)
                }
            }
            .frame(width: drawn, height: drawn)
            // An invisible hit area: at least 40 × 40 however small it's drawn (it doesn't take layout room).
            .padding(max(0, (40 - drawn) / 2))
            .contentShape(Rectangle())
            .padding(-max(0, (40 - drawn) / 2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("System configuration")
    }
}

/// The three radio toggles (Wi-Fi, P2P Wi-Fi, Bluetooth; any mix, at least one on), the Network section of
/// System Configuration on the host and the phones. The screen applies `choice` when it closes.
struct TransportToggles: View {
    let status: DittoStatus
    @Binding var choice: TransportSet
    @State private var hint: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            toggle("Wi-Fi", detail: "Shared Wi-Fi network. Fastest when everyone is on the same access point.",
                   icon: "net_wifi", isOn: choice.wifi, available: status.transportsAvailable.wifi) { choice.wifi = $0 }
            toggle("P2P Wi-Fi", detail: "Only can communicate with devices on the same Platform (Apple or Android)",
                   icon: "net_p2p", isOn: choice.p2pWifi, available: status.transportsAvailable.p2pWifi) { choice.p2pWifi = $0 }
            toggle("Bluetooth", detail: "Bluetooth LE. Slower, but works anywhere and between iPhone and Android.",
                   icon: "net_bluetooth", isOn: choice.bluetooth, available: status.transportsAvailable.bluetooth) { choice.bluetooth = $0 }
            if let hint {
                Text(hint).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
            }
        }
    }

    /// One radio as a pixel-art toggle: gold frame and bright icon when on, dark and dimmed when off.
    private func toggle(_ name: String, detail: String, icon: String, isOn: Bool, available: Bool, set: @escaping (Bool) -> Void) -> some View {
        Button {
            guard available else { return }
            if isOn && choice.count == 1 {
                hint = "Keep at least one on, or this device can't reach anyone."
                return
            }
            hint = nil
            set(!isOn)
        } label: {
            HStack(spacing: 12) {
                Group {
                    if let cg = UIArt.icon(icon) {
                        Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                    } else {
                        Image(systemName: "antenna.radiowaves.left.and.right").font(.title)
                    }
                }
                .frame(width: 48, height: 48)
                .saturation(isOn ? 1 : 0)
                .opacity(isOn ? 1 : 0.45)
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).font(.px(size: 18, .bold)).foregroundStyle(isOn ? Palette.gold : Palette.text)
                    Text(available ? detail : "Not available on this device.").font(.px(.caption2))
                        .foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 4)
                Text(isOn ? "ON" : "OFF").font(.px(size: 15, .bold))
                    .foregroundStyle(isOn ? Palette.background : Palette.muted)
                    .frame(width: 52) // fixed, so ON/OFF never changes how the text wraps
                    .padding(.vertical, 4)
                    .background(isOn ? Palette.ok : Color.black.opacity(0.4), in: Capsule())
            }
            // Same size on and off (only the look changes), so nothing below moves when toggling.
            .padding(.horizontal, 24)
            .padding(.vertical, 26)
            .frame(maxWidth: .infinity)
            .background {
                if isOn {
                    FramePanel("hero_card_frame")
                } else {
                    RoundedRectangle(cornerRadius: 10).fill(Palette.panel)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.muted.opacity(0.35), lineWidth: 1.5))
                }
            }
            .opacity(available ? 1 : 0.4)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(name), \(isOn ? "on" : "off")")
        .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
    }
}
