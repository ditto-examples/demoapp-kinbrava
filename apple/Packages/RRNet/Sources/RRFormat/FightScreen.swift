/// The iOS fight screen's pure choices (`FightScreenTests`), on top of `FightLayout.swift`'s twins.
/// Kotlin twins with the same vectors: android/net `FightScreen.kt` (`FightScreenTest`, `FightDropTest`, `CardDropTest`).

extension FightSection {
    /// `order` as it shows: no party row when nobody else is at the table (solo), so its space goes to the monsters.
    public static func shown(_ order: [FightSection], others: Int) -> [FightSection] {
        others > 0 ? order : order.filter { $0 != .party }
    }
}

extension CardKind {
    /// The card frame art (art/ui → Resources/UI): "card_frame_steel".
    public var frameArt: String { "card_frame_\(rawValue)" }

    /// A card's picture (art/cards → Resources/Cards), by its balance id: "card_cleave".
    public static func pictureArt(cardID: String) -> String { "card_\(cardID)" }

    /// The little tag under a card: what it does at a glance. Attacks name their element (physical, or none: STRIKE);
    /// support cards name who they go on (`target` is balance's: monster, self, ally, allyOrSelf).
    public static func tag(element: String?, target: String) -> String {
        switch target {
        case "self": return "SELF"
        case "ally": return "ALLY"
        case "allyOrSelf": return "ALLY · SELF"
        default:
            switch element {
            case "fire", "ice", "holy", "poison", "nature", "shadow": return element!.uppercased()
            default: return "STRIKE"
            }
        }
    }
}

/// Which room background the phone's monster panel shows.
public enum RoomBackdrop {
    /// The wing from the latest PhaseChange; an unknown one ("") keeps the last, so the panel never goes blank.
    public static func wing(current: String, incoming: String) -> String { incoming.isEmpty ? current : incoming }
}

extension FightSection {
    /// Party frames in one column: the larger ones on normal portrait phones; compact on short windows (a 17e-class
    /// phone, under 770 pt of window; closed foldables and phones on their side, `tight`) and while potions lie on the
    /// floor (their buttons take the height). The monster panel gives up height for the larger frames.
    public static func compactParty(height: Double, tight: Bool, lootOnFloor: Bool) -> Bool {
        tight || lootOnFloor || height < 770
    }
}

/// Where a dragged card goes when it's let go. Today's targeting rules, with the You card as one more hero:
/// a support card dropped on a hero is played on them if they can take it, else refused; otherwise anything
/// dropped on a living monster (attacks) or dragged up past the line / flicked up is released (attacks go to a
/// monster, self cards on you, a lone teammate's card on them).
public enum FightDrop: Equatable, Sendable {
    case onHero, refuse, release, nothing

    public static func outcome(isAttack: Bool, overHero: Bool, heroAccepts: Bool, overLivingMonster: Bool, draggedUp: Bool) -> FightDrop {
        if !isAttack && overHero { return heroAccepts ? .onHero : .refuse }
        if overLivingMonster || draggedUp { return .release }
        return .nothing
    }
}

/// The Message card's lines that teach the fight screen.
public enum FightHint {
    /// No card picked and nothing else to say: how to play a card in this layout (fits two lines on a 17e / Duo cover).
    public static let idle = "Drag attacks up to a monster · support onto a teammate or YOU"
}

extension FightDrop {
    /// Where a card was let go.
    public enum Zone: Equatable, Sendable {
        case monster
        /// A teammate's party card; `accepts`: the card can go on them now (the existing tap rule).
        case teammate(accepts: Bool)
        /// The You card.
        case you
    }

    /// What a card does there.
    public enum Result: Equatable, Sendable {
        /// An attack on the monster.
        case attack
        case castOnYou
        case castOnTeammate
        /// A card that can't go on you, let go over a monster: today's rule (a lone teammate gets it, else pick one),
        /// with a short reason when there's nobody to give it to.
        case teammateOnly
        /// Nothing happens.
        case refuse
    }

    /// The shared rules let you be the card's target (`target` is balance's): self and allyOrSelf cards. An ally card
    /// never goes on its caster in the Raid (shared `Raid.castSupport` drops the caster for ALLY), so Guard Ally, Mana Gift
    /// and Revive are never self-cast. Heal is allyOrSelf (2026-11-21): on you it heals you at once, no catch.
    public static func selfLegal(target: String) -> Bool { FightSection.canDropOnYou(target: target) }

    /// "If they drop a healing or helping card on a monster it's a self cast": any non-attack card let go over a
    /// monster goes on you when you may be its target; the You card takes the same cards; a teammate takes what the
    /// tap rule allows. Attacks only go on monsters.
    public static func result(target: String, selfLegal: Bool, zone: Zone) -> Result {
        if target == "monster" { return zone == .monster ? .attack : .refuse }
        switch zone {
        case .monster: return selfLegal ? .castOnYou : .teammateOnly
        case .you: return selfLegal ? .castOnYou : .refuse
        case .teammate(let accepts): return accepts ? .castOnTeammate : .refuse
        }
    }
}

extension FightDrop {
    /// Whether a support card can be played on a hero (the tap rule). `target` is balance's; `isMe`: the You card. On you:
    /// the cards that go on yourself (`FightSection.canDropOnYou`), while you're up. On a teammate (ally and allyOrSelf
    /// cards): the shared rules' `castSupport` — Revive only on a knocked-down one, a heal (`healCatch`) also saves a
    /// knocked-down one, every other card needs them standing, and nothing goes on the dead. So a Heal dragged onto a
    /// knocked-down teammate is played, as a tap on them always was.
    public static func heroAccepts(target: String, isMe: Bool, up: Bool, unconscious: Bool, revive: Bool, healCatch: Bool) -> Bool {
        if target == "monster" { return false }
        if isMe { return FightSection.canDropOnYou(target: target) && (target == "self" || up) }
        guard target == "ally" || target == "allyOrSelf" else { return false }
        if unconscious { return revive || healCatch }
        return up && !revive
    }
}

/// Which drop targets light up while something is picked or dragged (the party cards' and the You card's `armed`).
/// `potionHeld`: a belt potion is picked or being dragged (it goes on anyone). `cardTarget`: the picked or dragged
/// card's balance target, or nil. Kotlin twin: `FightArm` in android/net (`FightArmTest`, same vectors).
public enum FightArm {
    /// The party lights for a potion and for cards that can go on a teammate (ally, allyOrSelf).
    public static func party(potionHeld: Bool, cardTarget: String?) -> Bool {
        potionHeld || (cardTarget != nil && cardTarget != "monster" && cardTarget != "self")
    }

    /// The You card lights for a potion and for cards that can go on you (`FightSection.canDropOnYou`).
    public static func you(potionHeld: Bool, cardTarget: String?) -> Bool {
        potionHeld || FightSection.canDropOnYou(target: cardTarget)
    }
}

extension CardKind {
    /// The card frames' points per image pixel for a card of this size. The frame PNGs are 195×300 px; phones draw them
    /// at 0.4 (`phoneFrameScale`). A wider card (an iPad's, up to 132 pt) gets a larger scale so its 9-slice middle
    /// stretches at most `maxStretch` across, but never so large that it squeezes the height past `minSqueeze`.
    /// Twin: `CardKind.framePixelScale` in android/net.
    public static func framePixelScale(cardWidth: Double, cardHeight: Double) -> Double {
        let byWidth = cardWidth / (frameSize.width * maxStretch)
        let byHeight = cardHeight / (frameSize.height * minSqueeze)
        return max(phoneFrameScale, min(byWidth, byHeight))
    }
    public static let phoneFrameScale = 0.4
    public static let frameSize = (width: 195.0, height: 300.0)
    public static let maxStretch = 1.2
    public static let minSqueeze = 0.85

    /// The tag in the Arena (1v1, nobody else to help): a card that goes on an ally or yourself can only go on yourself.
    public static func tag(element: String?, target: String, arena: Bool) -> String {
        arena && (target == "ally" || target == "allyOrSelf") ? "SELF" : tag(element: element, target: target)
    }
}

/// Each living monster's drop and tap target is its whole column of the monster panel (the panel's full height across
/// its tile's width), not just its art, so a monster is easy to hit (the user, 2026-11-22). Kotlin twin:
/// `MonsterColumns` in android/net (same vectors).
public enum MonsterColumns {
    public struct Column: Equatable, Sendable {
        public let index: Int
        public let minX: Double
        public let maxX: Double
        public init(index: Int, minX: Double, maxX: Double) { self.index = index; self.minX = minX; self.maxX = maxX }
    }

    /// The monster whose column holds (`x`, `y`): `y` within the panel (`top`…`bottom`), `x` within a column, or in a
    /// gap between columns no wider than `gap` (the nearer column). Nil outside the panel.
    public static func hit(x: Double, y: Double, columns: [Column], top: Double, bottom: Double, gap: Double = 12) -> Int? {
        guard y >= top, y <= bottom, !columns.isEmpty else { return nil }
        if let c = columns.first(where: { x >= $0.minX && x <= $0.maxX }) { return c.index }
        let nearest = columns.min { distance(x, $0) < distance(x, $1) }!
        return distance(x, nearest) <= gap ? nearest.index : nil
    }

    private static func distance(_ x: Double, _ c: Column) -> Double { x < c.minX ? c.minX - x : x - c.maxX }
}
