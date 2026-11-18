import SwiftUI

/// Pixel-art cog (PixelLab `cog` icon) that opens the network sheet.
struct CogButton: View {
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
            .frame(width: 40, height: 40)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Network settings")
    }
}

/// The player's network sheet: turn Wi-Fi, peer-to-peer Wi-Fi and Bluetooth on or off (any mix,
/// at least one on). Close saves the choice and applies it to Ditto's transport config.
struct NetworkSheet: View {
    let client: TableClient
    let status: DittoStatus
    /// The connection to show (host, or Arena opponent), if any.
    let peer: HubPeer?
    let peerRole: String
    let onClose: () -> Void

    @State private var choice: TransportSet
    @State private var hint: String?

    init(client: TableClient, status: DittoStatus, peer: HubPeer?, peerRole: String, onClose: @escaping () -> Void) {
        self.client = client; self.status = status; self.peer = peer; self.peerRole = peerRole; self.onClose = onClose
        _choice = State(initialValue: status.transportSet)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    Text("NETWORK").font(.px(size: 22, .bold)).foregroundStyle(Palette.gold)
                    Spacer()
                    Text("Ditto \(status.sdkVersion)").font(.px(.caption2)).foregroundStyle(Palette.muted)
                }
                Text("Choose which radios this device uses to find other players. Turn some off to see how each one performs.")
                    .font(.px(.footnote)).foregroundStyle(Palette.muted)
                if client.transportsSetByHost {
                    Text("The host switched the whole table to \(status.transportSet.label). Your choice applies when you close this.")
                        .font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                }

                VStack(spacing: 10) {
                    toggle("Wi-Fi", detail: "Shared Wi-Fi network. Fastest when everyone is on the same access point.",
                           icon: "net_wifi", isOn: choice.wifi, available: status.transportsAvailable.wifi) { choice.wifi = $0 }
                    toggle("P2P Wi-Fi", detail: "Only can communicate with devices on the same Platform (Apple or Android)",
                           icon: "net_p2p", isOn: choice.p2pWifi, available: status.transportsAvailable.p2pWifi) { choice.p2pWifi = $0 }
                    toggle("Bluetooth", detail: "Bluetooth LE. Slower, but works anywhere and between iPhone and Android.",
                           icon: "net_bluetooth", isOn: choice.bluetooth, available: status.transportsAvailable.bluetooth) { choice.bluetooth = $0 }
                }
                if let hint {
                    Text(hint).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                }

                if let peer {
                    PeerCard(peer: peer, title: "\(peerRole) · \(peer.deviceName)")
                }

                PixelButton("CLOSE", icon: "checkmark") {
                    client.setLocalTransports(choice) // saves and updates the Ditto transport config
                    onClose()
                }
                .padding(.top, 4)
            }
            .padding(20)
        }
        .background(Palette.background)
        .font(.px(.body))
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
