import SwiftUI

/// Prototype colors (docs/05-art-direction.md direction; real pixel UI comes in Phase 4).
enum Palette {
    static let background = Color(red: 0.08, green: 0.06, blue: 0.11)
    static let panel = Color(red: 0.13, green: 0.10, blue: 0.18)
    static let gold = Color(red: 1.0, green: 0.84, blue: 0.37)
    static let text = Color(red: 0.95, green: 0.92, blue: 0.85)
    static let muted = Color(red: 0.73, green: 0.68, blue: 0.82)
    static let warn = Color(red: 1.0, green: 0.48, blue: 0.27)
    static let ok = Color(red: 0.45, green: 0.85, blue: 0.55)
    /// RaidScene.backgroundColor, so the host's detail view has no visible letterbox bars.
    static let scene = Color(red: 0.07, green: 0.12, blue: 0.13)
    /// One color per Raid slot.
    static let slots: [Color] = [
        Color(red: 1.0, green: 0.42, blue: 0.36),
        Color(red: 0.36, green: 0.68, blue: 1.0),
        Color(red: 0.45, green: 0.88, blue: 0.48),
        Color(red: 1.0, green: 0.80, blue: 0.30),
    ]
}

struct EventLog: View {
    let events: [String]
    var lines = 6
    var body: some View {
        VStack(alignment: .leading, spacing: 1) {
            ForEach(Array(events.suffix(lines).enumerated()), id: \.offset) { _, line in
                Text(line).lineLimit(2)
            }
        }
        .font(.px(.caption2))
        .foregroundStyle(Palette.muted)
    }
}
