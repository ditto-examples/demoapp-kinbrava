/// Presentation helpers for the player fight screen (game-style phone UI). Pure and unit tested.
/// Kotlin twin: `FightLayout.kt` in android/net (same vectors).

/// A card's frame kind, from its `element` in balance.json (physical, fire, ice, holy, poison, or none).
public enum CardKind: String, Sendable, Equatable {
    case steel, fire, ice, gold, poison, support

    /// physical→steel, fire→fire, ice→ice, holy→gold, poison→poison; nil or unknown→support.
    public static func of(element: String?) -> CardKind {
        switch element {
        case "physical": return .steel
        case "fire": return .fire
        case "ice": return .ice
        case "holy": return .gold
        case "poison", "nature": return .poison
        case "shadow": return .support
        default: return .support
        }
    }
}

/// The fight screen's sections, top to bottom.
public enum FightSection: String, Sendable, Equatable {
    case header, message, monsters, party, cards, belt, you

    public static let portrait: [FightSection] = [.header, .message, .monsters, .party, .cards, .belt, .you]
    public static let wideLeft: [FightSection] = [.monsters]
    public static let wideRight: [FightSection] = [.message, .party, .cards, .belt, .you]

    /// A card can be dropped on the "you" strip when its target is `self` or `allyOrSelf`.
    public static func canDropOnYou(target: String?) -> Bool { target == "self" || target == "allyOrSelf" }
}
