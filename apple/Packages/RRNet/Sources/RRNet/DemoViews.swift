import SwiftUI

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
