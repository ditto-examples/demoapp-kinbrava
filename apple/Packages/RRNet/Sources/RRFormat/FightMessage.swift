/// Which rows the fight screen's Message card shows, and the label for a player in feed lines. Pure and unit tested.
/// Kotlin twin: `FightMessage.kt` in android/net (same vectors).
public enum FightMessage {
    public enum Row: String, Sendable, Equatable { case warning, healCatch, other }

    /// Priority: monster warning, then heal catch, then the latest other message; at most 2 rows.
    public static func rows(warning: Bool, healCatch: Bool, other: Bool) -> [Row] {
        var rows: [Row] = []
        if warning { rows.append(.warning) }
        if healCatch { rows.append(.healCatch) }
        if other { rows.append(.other) }
        return Array(rows.prefix(2))
    }

    /// The Message card's fixed size (the user, 2026-11-22): exactly two text lines at the default text size, in pt/dp.
    /// A warning is one line with a compact INTERRUPT `interruptHeight` tall that reaches into the line's margins.
    /// Kotlin twin: `FightMessageLayout`.
    public enum Layout {
        public static let firstLine = 24
        public static let secondLine = 20
        public static let gap = 2
        /// Top and bottom, clear of the frame's border.
        public static let inset = 8
        public static let interruptHeight = 32
        /// The card at the default text size: about 62 (it was 92 with a two-line first row).
        public static var cardHeight: Int { inset + firstLine + gap + secondLine + inset }
    }
}

public enum PlayerLabel {
    /// Trimmed name if not empty, else trimmed class title if not empty, else "Hero".
    public static func name(name: String?, classTitle: String?) -> String {
        for candidate in [name, classTitle] {
            let t = (candidate ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty { return t }
        }
        return "Hero"
    }
}

/// The Message card's line for a Healed message. The rules report the HP a heal actually restored, so a party heal
/// (Holy Nova) or a caught heal on a hero already at full HP arrives as 0: that heal has no line (never "Healed +0").
public enum HealLine {
    public enum Quality: Sendable { case none, caught, perfect, missed }

    /// "Healed +36 · PERFECT" (on you) or "Your heal on Mira: +21 · missed"; nil when `amount` is 0.
    public static func text(amount: Int, onYou: Bool, targetName: String, quality: Quality) -> String? {
        guard amount > 0 else { return nil }
        let tail = switch quality {
        case .perfect: " · PERFECT"
        case .missed: " · missed"
        default: ""
        }
        let plus = "+\(NumberText.grouped(amount))"
        return onYou ? "Healed \(plus)\(tail)" : "Your heal on \(targetName): \(plus)\(tail)"
    }
}

/// The heal catch's grade: a tap (or swipe up) at `progress` of the window (0 at the prompt, 1 when it closes).
/// Accuracy `1 − |progress − sweet| / 0.5`, floored at 0; at or after 1 it's a miss (the host lands the miss heal).
/// Kotlin twin: `HealCatchGrade` in android/net (same vectors).
public enum HealCatchGrade {
    /// Where the marker is perfect, as a share of the window.
    public static let sweet = gameRule("catchSweet", [:]).number!.doubleValue

    public static func answer(progress: Double) -> (success: Bool, accuracy: Double) {
        guard progress.isFinite else { return (false, 0) }
        let grade = gameRule("catchGrade", ["progress": progress])
        return (grade.success.flag, grade.accuracy.number!.doubleValue)
    }
}

/// The TREASURE row on a Treasure room's results (phones). A taken potion stays in the row, labelled with its taker, so
/// a player sees their own claim land; the header shows the belt. Kotlin twin: `TreasureLabel` in android/net (same vectors).
public enum TreasureLabel {
    /// Who took a potion: nil while it's on the floor, "YOU" for your own, else the taker's name (`PlayerLabel`, class
    /// fallback); "TAKEN" when the State doesn't say who (`takerSlot` nil).
    public static func taker(claimed: Bool, takerSlot: Int?, mySlot: Int?, takerName: String?, takerClass: String?) -> String? {
        guard claimed else { return nil }
        guard let takerSlot else { return "TAKEN" }
        if takerSlot == mySlot { return "YOU" }
        return PlayerLabel.name(name: takerName, classTitle: takerClass)
    }

    public static func full(beltCount: Int, beltSlots: Int) -> Bool { beltCount >= beltSlots }

    /// "BELT 2/4 · TAP ONE · +50", or "BELT 4/4 · FULL".
    public static func header(beltCount: Int, beltSlots: Int) -> String {
        let belt = "BELT \(NumberText.grouped(min(beltCount, beltSlots)))/\(NumberText.grouped(beltSlots))"
        return full(beltCount: beltCount, beltSlots: beltSlots) ? "\(belt) · FULL" : "\(belt) · TAP ONE · +50"
    }
}

extension TreasureLabel {
    /// A taken potion is yours by seat (`takerSlot == mySlot`), never by its label: a teammate whose hero is named "You"
    /// gets a "YOU"-looking label but not your green highlight.
    public static func mine(claimed: Bool, takerSlot: Int?, mySlot: Int?) -> Bool {
        claimed && takerSlot != nil && takerSlot == mySlot
    }

    /// The row's line when no potion is listed: "ALL POTIONS TAKEN" once the raid State has arrived; before it (a phone
    /// that rejoins during the results gets the RoomResults first), nothing is known yet: "…".
    public static func emptyLine(stateArrived: Bool) -> String { stateArrived ? "ALL POTIONS TAKEN" : "…" }
}

extension PlayerLabel {
    /// The one class-name fallback for player labels (party frames, results rows, messages, potion takers): the
    /// catalog's class name, else the class id with its first letter capitalised. Twin: `PlayerLabel.classTitle`.
    public static func classTitle(classID: String, catalogName: String?) -> String {
        let t = (catalogName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty { return t }
        return classID.prefix(1).uppercased() + classID.dropFirst()
    }
}

/// The host's book of every name that sat at the table this run (by player id), so a potion taker who left before
/// CONTINUE still reads as themselves on the TREASURE row ("→ MIRA", not "→ HERO"). Host only (Android has no host).
public struct NameBook: Sendable, Equatable {
    private var names: [String: String] = [:]
    public init() {}

    /// Remembers `id`'s label; an empty one is ignored (the last real name stays).
    public mutating func remember(_ id: String, _ name: String) {
        let t = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.isEmpty { names[id] = t }
    }

    public func name(_ id: String) -> String? { names[id] }

    /// The live label when the player is still seated, else the remembered one, else "Hero" (`PlayerLabel`).
    public func label(id: String, live: String?) -> String { PlayerLabel.name(name: live, classTitle: names[id]) }
}
