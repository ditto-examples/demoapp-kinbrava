import Foundation

/// The duel's own words, which the SwiftUI duel (`ArenaDuelView`, `OpponentCardFace`, `ArenaMemberCard`, `ArenaChip`) typed
/// inline: moved here unchanged so the SpriteKit duel (`DuelScene`, plan 2026-12-04 Task 9) says exactly the same thing
/// from one place. Everything else the duel says comes from the shared rules as before (`ArenaMessage.lines`,
/// `ArenaFeedback.newest`, `ArenaChip.statuses`, `DuelTeams.castOn`, `countdownLine`, `watchLine`, `CardKind.tag`).
enum DuelText {
    /// The opponent's stand-in name before their document arrives.
    static let opponentFallback = "Opponent"
    /// Between status words and after the class.
    static let separator = " · "

    /// "180 / 300 HP" (the HP lines under the opponent card and on the party cards).
    static func hp(_ hp: Int, _ maxHp: Int) -> String { "\(NumberText.grouped(hp)) / \(NumberText.grouped(maxHp)) HP" }
    /// The screen reader's "180 of 300 HP".
    static func hpSpoken(_ hp: Int, _ maxHp: Int) -> String { "\(NumberText.grouped(hp)) of \(NumberText.grouped(maxHp)) HP" }

    /// The match clock, "2:05".
    static func clock(_ seconds: Int) -> String { String(format: "%d:%02d", seconds / 60, seconds % 60) }

    /// The opponent card's class line: "Mage", "Warrior · SHIELDED", "Mage · GUARDED".
    static func opponentClassLine(classID: String, shielded: Bool, tag: String?) -> String {
        classID.capitalized + (shielded ? separator + "SHIELDED" : "") + (tag.map { separator + $0 } ?? "")
    }

    /// The opponent card's weakness line while it glows: "WEAK: FIRE ×3".
    static func weakLine(_ glow: RaidElement) -> String { "WEAK: \(glow.label.uppercased()) ×3" }
    /// …and while it doesn't.
    static func noWeakLine(knockedOut: Bool) -> String { knockedOut ? "KNOCKED OUT" : "no weakness showing" }

    /// INCOMING! across the opponent card: "INCOMING! Firebolt (Fire)".
    static func incoming(_ card: RaidCard) -> String { "INCOMING! \(card.name)" + (card.element.map { " (\($0.label))" } ?? "") }
    /// The screen reader's "Incoming Firebolt, Fire".
    static func incomingSpoken(_ card: RaidCard) -> String { "Incoming \(card.name), \(card.element?.label ?? "no element")" }

    /// A party card's name: "Freya (you)" for me (not while watching).
    static func memberName(_ name: String, isMe: Bool, watched: Bool) -> String { isMe && !watched ? "\(name) (you)" : name }
    /// The party card's screen-reader label: "You, Freya, Mage, 250 / 300 HP".
    static func memberSpoken(name: String, classTitle: String, hpText: String, isMe: Bool, watched: Bool) -> String {
        (isMe && !watched ? "You, " : "") + "\(name), \(classTitle), \(hpText)"
    }

    /// A card's screen-reader label (`PlayingCard`, the duel's hand): "Firebolt, costs 2, 14 fire damage", plus
    /// ", not enough power" while it costs more than my power.
    static func cardSpoken(_ card: RaidCard, affordable: Bool) -> String {
        "\(card.name), costs \(card.cost), \(card.summary)\(affordable ? "" : ", not enough power")"
    }
    /// The 1v1 opponent card's hint: with a card picked, and without.
    static let opponentHintPicked = "Casts the selected card"
    static let opponentHintNoPick = "Select a card first"
    static func opponentHint(picked: Bool) -> String { picked ? opponentHintPicked : opponentHintNoPick }

    /// The power gauge's numbers, "4 / 10", and its fallback name.
    static func power(_ value: Double, _ maxPower: Int) -> String { "\(Int(value)) / \(maxPower)" }
    static let powerFallback = "Power"
}
