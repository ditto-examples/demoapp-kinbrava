import SwiftUI

/// Four big buttons: All / Wi-Fi / P2P Wi-Fi / Bluetooth, plus what the selected one means.
struct TransportPicker: View {
    let title: String
    let current: TransportMode
    let onSelect: (TransportMode) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.px(.caption)).foregroundStyle(Palette.muted)
            HStack(spacing: 6) {
                ForEach(TransportMode.allCases) { mode in
                    Button { onSelect(mode) } label: {
                        VStack(spacing: 2) {
                            Image(systemName: mode.symbol).font(.px(.title3))
                            Text(mode.label).font(.px(.caption, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                        }
                        .frame(maxWidth: .infinity, minHeight: 48)
                        .foregroundStyle(mode == current ? Palette.background : Palette.text)
                        .background(mode == current ? Palette.gold : Palette.panel, in: RoundedRectangle(cornerRadius: 8))
                        .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.5)))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("\(mode.label) transport")
                    .accessibilityAddTraits(mode == current ? .isSelected : [])
                }
            }
            Text(current.detail).font(.px(.caption2)).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
        }
    }
}

extension TransportMode {
    var symbol: String {
        switch self {
        case .all: return "antenna.radiowaves.left.and.right"
        case .wifi: return "wifi"
        case .p2pWifi: return "point.3.connected.trianglepath.dotted"
        case .bluetooth: return "dot.radiowaves.right"
        }
    }
}

/// Human names for Ditto presence connection types.
enum LinkNames {
    static func describe(_ transports: [String]) -> String {
        if transports.isEmpty { return "routed via another peer" }
        return transports.map { raw in
            switch raw.lowercased() {
            case "accesspoint": return "Wi-Fi"
            case "p2pwifi": return "P2P Wi-Fi"
            case "bluetooth": return "Bluetooth"
            case "websocket": return "Server"
            default: return raw
            }
        }.joined(separator: " + ")
    }
}

/// Live round-trip graph: last 60 pings, auto-scaled with a floor of 100 ms.
struct RttSparkline: View {
    let values: [Int]
    var color: Color = Palette.gold

    var body: some View {
        Canvas { context, size in
            let top = Double(max(100, values.max() ?? 100))
            // 100 ms guide line.
            let guideY = size.height * (1 - 100 / top)
            var guide = Path(); guide.move(to: CGPoint(x: 0, y: guideY)); guide.addLine(to: CGPoint(x: size.width, y: guideY))
            context.stroke(guide, with: .color(Palette.muted.opacity(0.35)), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
            guard values.count > 1 else { return }
            let step = size.width / Double(59)
            let offset = Double(60 - values.count) * step
            var line = Path()
            for (i, v) in values.enumerated() {
                let p = CGPoint(x: offset + Double(i) * step, y: size.height * (1 - Double(v) / top))
                if i == 0 { line.move(to: p) } else { line.addLine(to: p) }
            }
            context.stroke(line, with: .color(color), lineWidth: 2)
        }
        .accessibilityLabel("Round trip graph, last \(values.count) seconds")
    }
}

/// One player (host) or the host (player): big RTT, link badge, live graph, message rates.
struct PeerCard: View {
    let peer: HubPeer
    var title: String? = nil
    var color: Color = Palette.gold

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Circle().fill(peer.openTopics.contains(.ctrl) ? Palette.ok : Palette.warn).frame(width: 9, height: 9)
                Text(title ?? peer.deviceName).font(.px(.callout, .bold)).foregroundStyle(Palette.text).lineLimit(1)
                Spacer()
                Text(peer.rttMs.map { "\($0)" } ?? "—")
                    .font(.px(size: 28, .heavy)).foregroundStyle(color)
                Text("ms").font(.px(.caption)).foregroundStyle(Palette.muted)
            }
            Text(LinkNames.describe(peer.transports)).font(.px(.caption, .bold)).foregroundStyle(color)
            RttSparkline(values: peer.rttHistory, color: color).frame(height: 44)
            Text("median \(peer.rttMedianMs.map(String.init) ?? "—") ms · control \(peer.receivedPerSec[.ctrl] ?? 0)/s · live \(peer.receivedPerSec[.live] ?? 0)/s")
                .font(.px(.caption2)).foregroundStyle(Palette.muted)
        }
        .padding(10)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
    }
}
