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
    /// Death: the unconscious sweep and the dead hero's outline (also the monsters' HP bars).
    static let blood = Color(red: 0.85, green: 0.25, blue: 0.25)
    /// RaidScene.backgroundColor, so the host's detail view has no visible letterbox bars.
    static let scene = Color(red: 0.07, green: 0.12, blue: 0.13)
    /// One color per Raid slot.
    static let slots: [Color] = [
        Color(red: 1.0, green: 0.42, blue: 0.36),
        Color(red: 0.36, green: 0.68, blue: 1.0),
        Color(red: 0.45, green: 0.88, blue: 0.48),
        Color(red: 1.0, green: 0.80, blue: 0.30),
    ]
    /// One color per monster position in a room (its card outline, and the damage numbers it deals),
    /// so you can tell which monster hit you. Kept apart from the slot and element colors.
    /// Same values as Android's `MonsterColors`.
    static let monsters: [Color] = [
        Color(red: 0.69, green: 0.49, blue: 1.0),   // violet  #B07CFF
        Color(red: 0.21, green: 0.84, blue: 0.76),  // teal    #36D6C3
        Color(red: 1.0, green: 0.37, blue: 0.64),   // pink    #FF5FA2
        Color(red: 1.0, green: 0.69, blue: 0.23),   // amber   #FFB13B
    ]
    static func monster(_ index: Int) -> Color { monsters[((index % monsters.count) + monsters.count) % monsters.count] }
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
