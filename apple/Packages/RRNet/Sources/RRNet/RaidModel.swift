import Foundation
import RRProto
import SwiftUI
import ImageIO

// Swift presentation values for the C++ Raid room and balance catalog.

public enum RaidElement: String, Sendable, CaseIterable {
    case physical, fire, ice, holy, poison, nature, shadow

    /// From the Kotlin enum name ("FIRE").
    public init?(kotlinName: String) { self.init(rawValue: kotlinName.lowercased()) }

    var proto: RRElement {
        switch self {
        case .physical: return .physical
        case .fire: return .fire
        case .ice: return .ice
        case .holy: return .holy
        case .nature: return .nature
        case .shadow: return .shadow
        case .poison: return .poison
        }
    }

    init?(proto: RRElement) {
        switch proto {
        case .physical: self = .physical
        case .fire: self = .fire
        case .ice: self = .ice
        case .holy: self = .holy
        case .nature: self = .nature
        case .shadow: self = .shadow
        case .poison: self = .poison
        default: return nil
        }
    }

    public var label: String { rawValue.capitalized }

    /// Element colors (docs/01-game-design.md, "Hand"); every element also has a symbol.
    public var color: Color {
        switch self {
        case .physical: return Color(red: 0.80, green: 0.78, blue: 0.74)
        case .fire: return Color(red: 1.0, green: 0.38, blue: 0.24)
        case .ice: return Color(red: 0.45, green: 0.78, blue: 1.0)
        case .holy: return Color(red: 1.0, green: 0.84, blue: 0.37)
        case .nature: return .mint
        case .shadow: return .purple
        case .poison: return Color(red: 0.45, green: 0.88, blue: 0.40)
        }
    }

    public var symbol: String {
        switch self {
        case .physical: return "bolt.horizontal"
        case .fire: return "flame"
        case .ice: return "snowflake"
        case .holy: return "sun.max"
        case .nature: return "leaf"
        case .shadow: return "moon"
        case .poison: return "drop"
        }
    }
}

public enum RaidCardTarget: String, Sendable {
    case monster, ally, `self`, allyOrSelf

    /// From the Kotlin enum name ("ALLY_OR_SELF").
    public init(kotlinName: String) {
        switch kotlinName {
        case "ALLY": self = .ally
        case "CASTER": self = .self
        case "ALLY_OR_SELF": self = .allyOrSelf
        default: self = .monster
        }
    }
}

public struct RaidCard: Sendable, Identifiable, Equatable {
    public var id: UInt32 { wireID }
    public let wireID: UInt32
    public let name: String
    public let cost: Int
    /// Nil for cards with no element (support cards, Exploit).
    public let element: RaidElement?
    public let damage: Int
    public let freezes: Bool
    public let shatters: Bool
    public let targetsAll: Bool
    /// Area damage can still place a setup on just the aimed monster.
    let primaryOnly: Bool
    var usesMonsterAim: Bool { isAttack && (!targetsAll || primaryOnly) }
    public private(set) var target: RaidCardTarget
    /// One line for the card face (shared `CardText.summary`).
    public private(set) var summary: String
    private let duelSummary: String?
    func duelFace(solo: Bool) -> Self {
        var face = self
        face.summary = duelSummary ?? summary
        if solo && !isAttack { face.target = .self }
        return face
    }
    public let targetHint: String
    /// Its balance id ("cleave"): the card picture's name (`CardKind.pictureArt`). "" when unknown.
    public let cardID: String
    /// Brings a knocked-down teammate back up (Revive); it only goes on a knocked-down one.
    public let revive: Bool
    /// A heal the target catches (Heal); it also saves a knocked-down teammate (shared `castSupport`).
    public let healCatch: Bool
    /// Task 8, for the effects' self-card pick (`DuelFxInput.selfCast`): it blocks, dodges, guards or taunts (any of the
    /// shared `CardDef`'s `blockMs`, `dodgeMs`, `guardMs`, `tauntMs`); its heal on the caster in percent (`selfHealPct` +
    /// `soloHealPct` + `partyHealPct`); it siphons (`siphon`).
    public let shields: Bool
    public let selfHealPct: Int
    public let siphon: Bool

    public var isAttack: Bool { target == .monster }
    /// What the duel's effects need of this card (Task 8).
    public var fx: DuelFxCard {
        DuelFxCard(id: wireID, name: name, element: element?.rawValue ?? "", shields: shields, selfHealPct: selfHealPct, siphon: siphon)
    }
    /// Played on a teammate (Heal, Guard Ally, Mana Gift, Revive; Divine Shield optionally).
    public var needsTeammate: Bool { target == .ally }

    public init(wireID: UInt32, name: String, cost: Int, element: RaidElement?, damage: Int, freezes: Bool, shatters: Bool,
                targetsAll: Bool, primaryOnly: Bool = false, target: RaidCardTarget = .monster, summary: String = "", duelSummary: String? = nil, targetHint: String = "a monster", cardID: String = "",
                revive: Bool = false, healCatch: Bool = false, shields: Bool = false, selfHealPct: Int = 0, siphon: Bool = false) {
        self.wireID = wireID; self.name = name; self.cost = cost; self.element = element; self.cardID = cardID
        self.revive = revive; self.healCatch = healCatch
        self.shields = shields; self.selfHealPct = selfHealPct; self.siphon = siphon
        self.damage = damage; self.freezes = freezes; self.shatters = shatters; self.targetsAll = targetsAll
        self.primaryOnly = primaryOnly
        self.target = target; self.summary = summary; self.duelSummary = duelSummary; self.targetHint = targetHint
    }
}

public struct RaidClass: Sendable, Identifiable, Equatable {
    public let id: String
    public let name: String
    public let powerName: String
    public let role: String

    public let raidCardCount: Int
    public let tip: String

    public init(id: String, name: String, powerName: String, role: String = "", raidCardCount: Int = 0, tip: String = "") {
        self.raidCardCount = raidCardCount
        self.tip = tip
        self.id = id; self.name = name; self.powerName = powerName; self.role = role
    }

    /// Power bar color per class (docs/01-game-design.md, "Power bars").
    public var powerColor: Color {
        switch id {
        case "druid": return .mint
        case "warlock": return .purple
        case "ranger": return .green
        case "mage": return RaidElement.ice.color
        case "cleric": return RaidElement.holy.color
        default: return .orange
        }
    }

    var heroClass: RRHeroClass {
        switch id {
        case "warrior": return .warrior
        case "mage": return .mage
        case "cleric": return .cleric
        case "rogue": return .rogue
        case "druid": return .druid
        case "warlock": return .warlock
        case "ranger": return .ranger
        case "monk": return .monk
        default: return .unspecified
        }
    }

    static func id(for heroClass: RRHeroClass) -> String? {
        switch heroClass {
        case .warrior: return "warrior"
        case .mage: return "mage"
        case .cleric: return "cleric"
        case .rogue: return "rogue"
        case .druid: return "druid"
        case .warlock: return "warlock"
        case .ranger: return "ranger"
        case .monk: return "monk"
        default: return nil
        }
    }
}

/// Card, class, monster and loot names plus the power settings the phones need to draw their screen.
public struct RaidCatalog: Sendable {
    public let cards: [RaidCard]
    public let classes: [RaidClass]
    public let monsterNames: [UInt32: String]
    public let lootNames: [UInt32: String]
    public let powerMax: Int
    public let refillPerSecond: Int
    /// Heal catch window on the recipient's phone.
    public let healWindowMs: Int
    /// Potions a belt holds.
    public let beltSlots: Int
    /// The revive window per difficulty (balance `raid.reviveWindowMs`).
    public let reviveWindowMs: [RaidDifficulty: Int]
    /// Telegraphed monster abilities by wire id (balance `abilities`).
    public let abilities: [UInt32: RaidAbility]
    /// Placeholder art: a monster drawn with another monster's sprite (bosses use their wing's elite; balance `art`).
    public let monsterArt: [UInt32: UInt32]
    /// The Interrupt button's reserved Cast wire id (balance `raid.interruptWireId`).
    public let interruptWireID: UInt32
    /// The heal-catch overlay's hint, with balance `heal`'s numbers (shared `CardText.healCatch`).
    public let healCatchText: String
    /// Wing names by id (balance `wings`: "fungal_cavern" → "Fungal Cavern"), for the room results title.
    public let wingNames: [String: String]
    /// Power every hero gets when the next room starts after the results (balance `raid.betweenRoomPower`).
    public let betweenRoomPower: Int
    /// When each count of a counted ability starts in a wind-up of the given length (shared `AbilityCounts.beatStartsMs`;
    /// Always Rock's three-count). Empty for an ability without a count.
    public let beatStartsMs: @Sendable (_ abilityWireID: UInt32, _ windupMs: Int64) -> [Int64]

    /// "Fungal Cavern" (the id itself if the balance has no such wing).
    public func wingName(_ id: String) -> String { wingNames[id] ?? id.replacingOccurrences(of: "_", with: " ").capitalized }

    /// "20 s to revive" for a difficulty.
    public func reviveText(_ d: RaidDifficulty) -> String { "\((reviveWindowMs[d] ?? 0) / 1000) s to revive" }

    public init(cards: [RaidCard], classes: [RaidClass], monsterNames: [UInt32: String], lootNames: [UInt32: String] = [:],
                powerMax: Int, refillPerSecond: Int, healWindowMs: Int = 1500, beltSlots: Int = 2,
                reviveWindowMs: [RaidDifficulty: Int] = [:], abilities: [UInt32: RaidAbility] = [:],
                monsterArt: [UInt32: UInt32] = [:], interruptWireID: UInt32 = 0, healCatchText: String = "TAP OR SWIPE UP",
                wingNames: [String: String] = [:], betweenRoomPower: Int = 0,
                beatStartsMs: @escaping @Sendable (UInt32, Int64) -> [Int64] = { _, _ in [] }) {
        self.cards = cards; self.classes = classes; self.monsterNames = monsterNames; self.lootNames = lootNames
        self.powerMax = powerMax; self.refillPerSecond = refillPerSecond; self.healWindowMs = healWindowMs
        self.beltSlots = beltSlots; self.reviveWindowMs = reviveWindowMs
        self.abilities = abilities; self.monsterArt = monsterArt; self.interruptWireID = interruptWireID
        self.healCatchText = healCatchText
        self.wingNames = wingNames; self.betweenRoomPower = betweenRoomPower
        self.beatStartsMs = beatStartsMs
    }

    public func card(_ wireID: UInt32) -> RaidCard? { cards.first { $0.wireID == wireID } }
    public func heroClass(_ id: String) -> RaidClass? { classes.first { $0.id == id } }
    /// A class's player-facing name: the one fallback for player labels (`PlayerLabel.classTitle`).
    public func className(_ id: String) -> String { PlayerLabel.classTitle(classID: id, catalogName: heroClass(id)?.name) }
    /// The same with no catalog yet: the class id capitalised.
    public static func className(_ id: String, in catalog: RaidCatalog?) -> String {
        catalog?.className(id) ?? PlayerLabel.classTitle(classID: id, catalogName: nil)
    }
}

/// A telegraphed monster ability (balance `abilities`): a charge on one hero, a slam on everyone, or a heal (the monster
/// heals itself, e.g. Adam Fish's Executive Recovery: no hero is hit; Interrupt or freeze it).
public struct RaidAbility: Sendable, Equatable {
    public enum Kind: Sendable { case charge, slam, heal }
    public let wireID: UInt32
    public let name: String
    public let kind: Kind
    /// A boss's own move (lethal on Hard).
    public let signature: Bool
    /// The counters it accepts, as the targeted phone's warning lists them (shared `AbilityText.counters`).
    public let counters: String

    /// Beats in the wind-up (Always Rock's three-count; 0 = none).
    public let counts: Int

    public init(wireID: UInt32, name: String, kind: Kind, signature: Bool, counters: String = "", counts: Int = 0) {
        self.wireID = wireID; self.name = name; self.kind = kind; self.signature = signature; self.counters = counters
        self.counts = counts
    }
}

/// The ability a monster is winding up (shared `Telegraph`). `landsAtMs` moves later while the monster is frozen.
public struct RaidTelegraphSnapshot: Sendable, Equatable {
    public let abilityWireID: UInt32
    /// The hero a charge is aimed at (nil = everyone: a slam).
    public let targetID: String?
    public let startMs: Int64
    public let landsAtMs: Int64

    public init(abilityWireID: UInt32, targetID: String?, startMs: Int64, landsAtMs: Int64) {
        self.abilityWireID = abilityWireID; self.targetID = targetID; self.startMs = startMs; self.landsAtMs = landsAtMs
    }

    /// Ms until it lands (0 once due).
    public func msLeft(_ nowMs: Int64) -> Int64 { max(0, landsAtMs - nowMs) }
    /// The whole wind-up so far, freeze pauses included (the countdown ring's full sweep).
    public var windupMs: Int64 { landsAtMs - startMs }
}

/// One hero an ability or attack reached (shared `RaidEvent.MonsterAttack`).
public struct RaidHit: Sendable {
    public let monsterIndex: Int
    public let targetID: String
    public let damage: Int
    public let blocked: Bool
    public let dodged: Bool
    public let guardID: String?
    public let knockedDown: Bool

    public init(monsterIndex: Int, targetID: String, damage: Int, blocked: Bool, dodged: Bool, guardID: String?, knockedDown: Bool) {
        self.monsterIndex = monsterIndex; self.targetID = targetID; self.damage = damage; self.blocked = blocked
        self.dodged = dodged; self.guardID = guardID; self.knockedDown = knockedDown
    }
}

public enum RaidCastStatus: Sendable { case ok, noPower, invalid, noTarget, knockedDown }

public enum RaidCombo: String, Sendable, CaseIterable {
    case shatter, steamBurst, toxicFlare, judgment

    public init?(kotlinName: String) {
        switch kotlinName {
        case "SHATTER": self = .shatter
        case "STEAM_BURST": self = .steamBurst
        case "TOXIC_FLARE": self = .toxicFlare
        case "JUDGMENT": self = .judgment
        default: return nil
        }
    }

    public var title: String {
        switch self {
        case .shatter: return "SHATTER!"
        case .steamBurst: return "STEAM BURST!"
        case .toxicFlare: return "TOXIC FLARE!"
        case .judgment: return "JUDGMENT!"
        }
    }

    public var color: Color {
        switch self {
        case .shatter: return RaidElement.ice.color
        case .steamBurst: return Color(white: 0.9)
        case .toxicFlare: return RaidElement.poison.color
        case .judgment: return RaidElement.holy.color
        }
    }

    var proto: RRCombo {
        switch self {
        case .shatter: return .shatter
        case .steamBurst: return .steamBurst
        case .toxicFlare: return .toxicFlare
        case .judgment: return .judgment
        }
    }

    init?(proto: RRCombo) {
        switch proto {
        case .shatter: self = .shatter
        case .steamBurst: self = .steamBurst
        case .toxicFlare: self = .toxicFlare
        case .judgment: self = .judgment
        default: return nil
        }
    }
}

public enum RaidRoomKind: String, Sendable {
    case normal, elite, treasure, boss

    public init(kotlinName: String) { self = RaidRoomKind(rawValue: kotlinName.lowercased()) ?? .normal }

    var proto: RRRoomKind {
        switch self {
        case .normal: return .normal
        case .elite: return .elite
        case .treasure: return .treasure
        case .boss: return .boss
        }
    }

    init(proto: RRRoomKind) {
        switch proto {
        case .elite: self = .elite
        case .treasure: self = .treasure
        case .boss: self = .boss
        default: self = .normal
        }
    }
}

public enum RaidCatchQuality: Sendable {
    case perfect, caught, missed

    var proto: RRCatchQuality {
        switch self {
        case .perfect: return .perfect
        case .caught: return .caught
        case .missed: return .missed
        }
    }
}

public struct RaidCastOutcome: Sendable {
    public let status: RaidCastStatus
    public let cardWireID: UInt32
    public let damage: Int
    public let weakness: Bool
    public let combo: Bool
    public let shattered: Bool
    public let froze: Bool
    public let killed: Bool
    public let combos: [RaidCombo]
    public let kills: Int
    /// Monster aimed at (-1 = none or all).
    public let monsterIndex: Int
    /// Support cards: the hero it landed on.
    public let targetPlayerID: String?
    public let catchID: Int

    public init(status: RaidCastStatus, cardWireID: UInt32, damage: Int, weakness: Bool, combo: Bool, shattered: Bool, froze: Bool,
                killed: Bool, combos: [RaidCombo] = [], kills: Int = 0, monsterIndex: Int = -1, targetPlayerID: String? = nil, catchID: Int = 0) {
        self.status = status; self.cardWireID = cardWireID; self.damage = damage; self.weakness = weakness
        self.combo = combo; self.shattered = shattered; self.froze = froze; self.killed = killed
        self.combos = combos; self.kills = kills; self.monsterIndex = monsterIndex
        self.targetPlayerID = targetPlayerID; self.catchID = catchID
    }
}

public struct RaidMonsterSnapshot: Sendable, Equatable {
    public let index: Int
    public let wireID: UInt32
    public let name: String
    /// An elite (★). A boss is `boss`, not elite.
    public let elite: Bool
    /// The run's boss (killing it wins the raid).
    public let boss: Bool
    /// The ability it is winding up (at most one monster in a room has one).
    public let telegraph: RaidTelegraphSnapshot?
    public let hp: Int
    public let maxHp: Int
    public let hpPercent: Int
    public let weakness: RaidElement
    public let glowing: Bool
    public let frozen: Bool
    public let poisoned: Bool
    public let marked: Bool
    public let setups: String
    public var alive: Bool { hp > 0 }

    public init(index: Int, wireID: UInt32, name: String, elite: Bool, hp: Int, maxHp: Int, hpPercent: Int, weakness: RaidElement,
                glowing: Bool, frozen: Bool, poisoned: Bool, marked: Bool, setups: String = "", boss: Bool = false, telegraph: RaidTelegraphSnapshot? = nil) {
        self.index = index; self.wireID = wireID; self.name = name; self.elite = elite
        self.boss = boss; self.telegraph = telegraph
        self.hp = hp; self.maxHp = maxHp; self.hpPercent = hpPercent
        self.weakness = weakness; self.glowing = glowing; self.frozen = frozen; self.poisoned = poisoned; self.marked = marked; self.setups = setups
    }
}

/// Raid hero states (D&D style): up; unconscious at 0 HP while the revive window runs; dead.
public enum RaidHeroLife: String, Sendable { case up, unconscious, dead }

/// The players' majority vote in the lobby; sets the revive window (balance `raid.reviveWindowMs`).
public enum RaidDifficulty: String, Sendable, CaseIterable, Identifiable {
    case easy, normal, hard
    public var id: String { rawValue }
}

extension RaidHeroLife {
    var proto: RRHeroLife {
        switch self {
        case .up: .up
        case .unconscious: .unconscious
        case .dead: .dead
        }
    }
    init(proto: RRHeroLife) {
        switch proto {
        case .unconscious: self = .unconscious
        case .dead: self = .dead
        default: self = .up
        }
    }
}

extension RaidDifficulty {
    var proto: RRDifficulty {
        switch self {
        case .easy: .easy
        case .normal: .normal
        case .hard: .hard
        }
    }
    init?(proto: RRDifficulty) {
        switch proto {
        case .easy: self = .easy
        case .normal: self = .normal
        case .hard: self = .hard
        default: return nil
        }
    }
    public var title: String { rawValue.uppercased() }
}

public struct RaidPlayerSnapshot: Sendable, Equatable {
    public let id: String
    public let classID: String
    public let powerMilli: Int
    public let hand: [UInt32]
    public let hp: Int
    public let maxHp: Int
    /// Unconscious: ms left before death (paused while away). 0 otherwise.
    public let downMs: Int
    public let blocking: Bool
    public let dodging: Bool
    public let guardedBy: String?
    public let regenTicks: Int
    public let ward: Int
    public let taunting: Bool
    public let life: RaidHeroLife
    /// The full revive window (for the red sweep).
    public let reviveWindowMs: Int
    /// The phone is gone: protected (no hits, clock paused, not counted for room size).
    public let away: Bool
    /// While away: ms left in the protection bubble (0 = the card reads AWAY).
    public let shieldMs: Int
    /// Belt potions (loot wire ids).
    public let belt: [UInt32]
    /// The monster that hit this hero last (-1 = none).
    public let lastHitBy: Int
    /// This player's difficulty vote in the lobby (nil = none yet).
    public let vote: RaidDifficulty?
    /// This hero's Interrupt for the run is still unused.
    public let interruptReady: Bool
    /// Can't act: unconscious or dead.
    public var down: Bool { life != .up }
    public var shielded: Bool { blocking || dodging }

    public init(id: String, classID: String, powerMilli: Int, hand: [UInt32], hp: Int = 0, maxHp: Int = 0, downMs: Int = 0,
                blocking: Bool = false, dodging: Bool = false, guardedBy: String? = nil, regenTicks: Int = 0, ward: Int = 0, taunting: Bool = false,
                life: RaidHeroLife = .up, reviveWindowMs: Int = 0, away: Bool = false, shieldMs: Int = 0,
                belt: [UInt32] = [], lastHitBy: Int = -1, vote: RaidDifficulty? = nil, interruptReady: Bool = false) {
        self.id = id; self.classID = classID; self.powerMilli = powerMilli; self.hand = hand
        self.hp = hp; self.maxHp = maxHp; self.downMs = downMs; self.blocking = blocking; self.dodging = dodging
        self.regenTicks = regenTicks; self.ward = ward
        self.guardedBy = guardedBy; self.taunting = taunting
        self.life = life; self.reviveWindowMs = reviveWindowMs; self.away = away; self.shieldMs = shieldMs
        self.belt = belt; self.lastHitBy = lastHitBy; self.vote = vote; self.interruptReady = interruptReady
    }
}

public struct RaidLootSnapshot: Sendable, Equatable {
    public let lootID: Int
    public let itemWireID: UInt32
    public let name: String
    public let claimedBy: String?

    public init(lootID: Int, itemWireID: UInt32, name: String, claimedBy: String?) {
        self.lootID = lootID; self.itemWireID = itemWireID; self.name = name; self.claimedBy = claimedBy
    }
}

public struct RaidSnapshot: Sendable, Equatable {
    public let roomIndex: Int
    public let kind: RaidRoomKind
    /// Wing id from balance.json ("fungal_cavern").
    public let wing: String
    public let monsters: [RaidMonsterSnapshot]
    public let cleared: Bool
    public let players: [RaidPlayerSnapshot]
    public let loot: [RaidLootSnapshot]
    public let score: Int
    public let combos: Int
    public let knockdowns: Int
    /// No connected hero was left up: the raid is lost.
    public let lost: Bool
    /// The room clock: ms until the monsters enrage (0 once they have; stops when the room is cleared).
    public let roomMsLeft: Int
    /// The room clock ran out: the monsters hit harder and attack more often until the room is cleared.
    public let enraged: Bool
    /// The boss room was cleared: the raid is won.
    public let won: Bool
    /// Rooms in this run, the boss room included.
    public let roomCount: Int

    /// The first living monster.
    public var monster: RaidMonsterSnapshot? { monsters.first { $0.alive } ?? monsters.first }

    public init(roomIndex: Int, kind: RaidRoomKind, wing: String = "fungal_cavern", monsters: [RaidMonsterSnapshot], cleared: Bool,
                players: [RaidPlayerSnapshot], loot: [RaidLootSnapshot], score: Int, combos: Int, knockdowns: Int, lost: Bool = false,
                roomMsLeft: Int = 0, enraged: Bool = false, won: Bool = false, roomCount: Int = 0) {
        self.roomIndex = roomIndex; self.kind = kind; self.wing = wing; self.monsters = monsters; self.cleared = cleared; self.players = players
        self.loot = loot; self.score = score; self.combos = combos; self.knockdowns = knockdowns; self.lost = lost
        self.roomMsLeft = roomMsLeft; self.enraged = enraged; self.won = won; self.roomCount = roomCount
    }

    /// A stream wing as its balance id (RoomResults.wing, PhaseChange.wing); "" when unknown.
    static func wingID(_ wing: RRWing) -> String {
        switch wing {
        case .crypt: "crypt"
        case .fungalCavern: "fungal_cavern"
        case .frozenLibrary: "frozen_library"
        case .lavaForge: "lava_forge"
        case .lavaThrone: "lava_throne"
        case .castleGreatHall: "castle_great_hall"
        case .castleChapelCrypt: "castle_chapel_crypt"
        case .castleThroneRoom: "castle_throne_room"
        case .jungleTrail: "jungle_trail"
        case .jungleRuinCrossing: "jungle_ruin_crossing"
        case .jungleTempleCourtyard: "jungle_temple_courtyard"
        case .jungleBossCrater: "jungle_boss_crater"
        case .officeCubes: "office_cubes"
        default: ""
        }
    }

    /// The wing as a stream enum (PhaseChange.wing).
    var wingProto: RRWing { Self.wingProto(wing) }

    static func wingProto(_ wing: String) -> RRWing {
        switch wing {
        case "crypt": .crypt
        case "fungal_cavern": .fungalCavern
        case "frozen_library": .frozenLibrary
        case "lava_forge": .lavaForge
        case "lava_throne": .lavaThrone
        case "castle_great_hall": .castleGreatHall
        case "castle_chapel_crypt": .castleChapelCrypt
        case "castle_throne_room": .castleThroneRoom
        case "jungle_trail": .jungleTrail
        case "jungle_ruin_crossing": .jungleRuinCrossing
        case "jungle_temple_courtyard": .jungleTempleCourtyard
        case "jungle_boss_crater": .jungleBossCrater
        case "office_cubes": .officeCubes
        default: .unspecified
        }
    }
}

/// What happened on the host, from the shared `RaidRoom.drainEvents()`.
public enum RaidHostEvent: Sendable {
    case monsterAttack(monsterIndex: Int, targetID: String, damage: Int, blocked: Bool, dodged: Bool, guardID: String?, knockedDown: Bool)
    case poisonTick(monsterIndex: Int, damage: Int, killed: Bool)
    case splash(byID: String, damage: Int, kills: Int)
    case catchPrompt(catchID: Int, fromID: String, toID: String, windowMs: Int)
    case healed(fromID: String, toID: String, amount: Int, quality: RaidCatchQuality?)
    case heroDown(id: String)
    case heroUp(id: String, revivedBy: String?)
    case heroDied(id: String)
    case itemUsed(byID: String, toID: String, itemWireID: UInt32)
    case raidLost(roomIndex: Int, score: Int)
    case lootDropped(lootID: Int, itemWireID: UInt32)
    case lootClaimed(lootID: Int, itemWireID: UInt32, playerID: String)
    case roomCleared(roomIndex: Int, clean: Bool, points: Int)
    /// A monster started winding up an ability (phones: Targeted).
    case abilityTelegraph(monsterIndex: Int, telegraph: RaidTelegraphSnapshot)
    /// The ability landed; one hit per hero it reached (empty: a charge that fizzled).
    case abilityLanded(monsterIndex: Int, abilityWireID: UInt32, hits: [RaidHit])
    /// `byID` spent their Interrupt and the ability never landed.
    case abilityInterrupted(monsterIndex: Int, abilityWireID: UInt32, byID: String)
    /// The room clock ran out.
    case enraged(roomIndex: Int)
    /// The boss fell: the raid is won (`score` is final).
    case raidWon(score: Int)
    /// A monster's recovery (a heal ability) landed: it healed `amount` to `hp`.
    case monsterRecovered(monsterIndex: Int, abilityWireID: UInt32, amount: Int, hp: Int)
    /// A monster entered phase two (its recovery landed or was interrupted): quicker gaps and tells.
    case phaseTwo(monsterIndex: Int)
    /// Room `roomIndex`'s results opened or changed (someone continued, went away or came back): send RoomResults.
    case resultsUpdated(roomIndex: Int)
    /// Room `roomIndex` began (`kind` normal / elite / treasure / boss, in `wing`); `runStart` when it began the run.
    case roomStarted(roomIndex: Int, kind: String, wing: String, runStart: Bool)
    /// A monster died to `byID`'s card, splash, poison or reflection (`cause` card / splash / poison / reflect).
    case monsterDied(monsterIndex: Int, byID: String, cause: String)
    /// `byID`'s card was cast and accepted; after the cast's deaths, splash and heals. `heal`: a support card that restores HP.
    case castLanded(byID: String, cardWireID: UInt32, element: String, attack: Bool, weakness: Bool, kills: Int, heal: Bool)
}

/// One hero's numbers on the room results screen (shared `RaidStats`): HP taken off monsters, HP actually
/// restored, unconscious teammates brought back up.
public struct RaidHeroStats: Sendable, Equatable {
    public let damage: Int
    public let healing: Int
    public let saves: Int
    public init(damage: Int = 0, healing: Int = 0, saves: Int = 0) { self.damage = damage; self.healing = healing; self.saves = saves }
}

/// One seated hero's row in the rules' results (shared `HeroResultView`).
public struct RaidHeroResultSnapshot: Sendable, Equatable {
    public let id: String
    public let classID: String
    public let room: RaidHeroStats
    public let run: RaidHeroStats
    public let continued: Bool
    public let away: Bool
    public init(id: String, classID: String, room: RaidHeroStats, run: RaidHeroStats, continued: Bool, away: Bool) {
        self.id = id; self.classID = classID; self.room = room; self.run = run; self.continued = continued; self.away = away
    }
}

/// The rules' results screen after a cleared room (shared `ResultsView`): as of the clear. `lastRoom`: the boss
/// room (the raid is won; nothing to continue).
public struct RaidResultsSnapshot: Sendable, Equatable {
    public let roomIndex: Int
    public let kind: RaidRoomKind
    public let wing: String
    public let roomCount: Int
    public let roomPoints: Int
    public let score: Int
    public let roomMs: Int
    public let runMs: Int
    public let combos: Int
    public let runCombos: Int
    public let heroes: [RaidHeroResultSnapshot]
    public let ready: Int
    public let needed: Int
    public let msLeft: Int
    public let lastRoom: Bool
    public init(roomIndex: Int, kind: RaidRoomKind, wing: String, roomCount: Int, roomPoints: Int, score: Int, roomMs: Int, runMs: Int,
                combos: Int, runCombos: Int, heroes: [RaidHeroResultSnapshot], ready: Int, needed: Int, msLeft: Int, lastRoom: Bool) {
        self.roomIndex = roomIndex; self.kind = kind; self.wing = wing; self.roomCount = roomCount; self.roomPoints = roomPoints
        self.score = score; self.roomMs = roomMs; self.runMs = runMs; self.combos = combos; self.runCombos = runCombos
        self.heroes = heroes; self.ready = ready; self.needed = needed; self.msLeft = msLeft; self.lastRoom = lastRoom
    }
}

/// The host's rules engine: implemented by `SharedRaidRules` over the C++ Raid room.
public protocol RaidRules: AnyObject {
    var catalog: RaidCatalog { get }
    var started: Bool { get }
    @discardableResult func addPlayer(id: String, classID: String, nowMs: Int64) -> Bool
    func removePlayer(id: String)
    func startRoom(nowMs: Int64)
    /// Lands monster attacks, poison and heal timeouts; starts the next room after a clear. True if it did.
    func tick(nowMs: Int64) -> Bool
    /// `monsterIndex` -1 = first living monster; `targetPlayerID` for teammate cards.
    func cast(playerID: String, cardWireID: UInt32, monsterIndex: Int, targetPlayerID: String?, nowMs: Int64) -> RaidCastOutcome
    /// The heal recipient's answer; returns HP healed, nil if unknown.
    func catchResult(playerID: String, catchID: Int, success: Bool, accuracy: Float, nowMs: Int64) -> Int?
    /// First tap wins.
    func claimLoot(playerID: String, lootID: Int, nowMs: Int64) -> Bool
    func drainEvents() -> [RaidHostEvent]
    func snapshot(nowMs: Int64) -> RaidSnapshot
    /// The players' majority vote (ties: the easier); fixed once the raid has started.
    var difficulty: RaidDifficulty { get set }
    /// A player's difficulty vote in the lobby.
    func vote(id: String, difficulty: RaidDifficulty)
    /// The host's pick (System Configuration, `RR_DIFFICULTY`): a difficulty fixes it, nil hands it back to the
    /// players' vote. In the lobby it applies at once; during a run, from the next run (`RaidRoom.setHostDifficulty`).
    func setHostDifficulty(_ difficulty: RaidDifficulty?)
    /// The host's fixed pick in force (nil = the players' vote).
    var lockedDifficulty: RaidDifficulty? { get }
    /// A pick made during the run, waiting for the next run: `.some(nil)` = back to the players' vote.
    var pendingHostDifficulty: RaidDifficulty?? { get }
    /// The host lost (or got back) this player's phone: protection bubble, paused clock, room rescaled.
    func setAway(id: String, away: Bool, nowMs: Int64)
    /// Back to the lobby: everyone seated alive again, rooms and score start over, the table opens.
    func reset(nowMs: Int64)
    /// The host ended the raid: no more casts, attacks, catches or loot until `reset`.
    func end()
    /// What an ability would do to a hero with `targetMaxHp` if it landed now, before counters (Targeted.damage).
    func abilityDamage(abilityWireID: UInt32, targetMaxHp: Int) -> Int
    /// Room results: this player tapped CONTINUE on room `roomIndex`'s results. False for a late or repeated one.
    @discardableResult func continueRoom(id: String, roomIndex: Int, nowMs: Int64) -> Bool
    /// Room results: the host tapped CONTINUE; the next room starts on the next `tick`. False when nothing is open.
    @discardableResult func hostContinue(nowMs: Int64) -> Bool
    /// The room results screen (as of the clear), or nil while a room is fought, in the lobby, after a loss or End raid.
    func results(nowMs: Int64) -> RaidResultsSnapshot?
    /// The run's `runs` record (shared C++ rules, Kotlin `RunRecords.fromRoom`): every seat in `seats` with its run totals, the
    /// outcome (won / lost / else ended), score, rooms cleared and difficulty. Nil before the run started.
    func runRecord(runID: String, startedAtMs: Int64, endedAtMs: Int64, hostCode: String, tableLabel: String,
                   eventName: String?, seats: [RunSeatInput], nowMs: Int64) -> Stats.RunRecord?
    /// Ditto Office (the hidden one-room run) as the next run; lobby only (false and no change once a run started).
    @discardableResult func requestDittoOffice() -> Bool
    /// "Back to normal": the next run is the difficulty's again; lobby only (false and no change once a run started).
    @discardableResult func clearDittoOffice() -> Bool
    /// The hidden run set for the next run or this one ("ditto_office"; PhaseChange.special_run), nil for a normal run.
    var specialRun: String? { get }
}

/// Hidden runs' ids (`PhaseChange.special_run`, the `runs` record's difficulty; shared C++ `RaidRoom`, Kotlin `RaidRoom.DITTO_OFFICE`).
public enum RaidSpecialRun {
    /// Ditto Office: Adam Fish alone in the Office Cubes.
    public static let dittoOffice = "ditto_office"
}

/// Ditto Office's words in the lobbies (host and phones; Android's twin is `DittoOfficeText` in MainActivity.kt).
public enum DittoOfficeText {
    public static let title = "DITTO OFFICE"
    /// The lobby line (user, 2026-11-20).
    public static let lobbyLine = "It takes a team to beat the CEO."
}

/// One seat for the run record, as the host knows it (Kotlin `RunSeat`): the rules' player id, the phone's hero id
/// (Hello; a bot's own stable id), device code and hero name (presence), portrait, bot (host bot or bot-mode phone)
/// and the phone's claim-code hash (Hello; nil for bots and phones that sent none).
public struct RunSeatInput: Sendable, Equatable {
    public let playerID: String
    public let heroID: String
    public let deviceCode: String
    public let characterName: String
    public let portraitID: Int
    public let isBot: Bool
    public let codeHash: String?

    public init(playerID: String, heroID: String, deviceCode: String, characterName: String, portraitID: Int, isBot: Bool, codeHash: String?) {
        self.playerID = playerID; self.heroID = heroID; self.deviceCode = deviceCode; self.characterName = characterName
        self.portraitID = portraitID; self.isBot = isBot; self.codeHash = codeHash
    }
}

/// The portrait gallery (art/portraits, made with PixelLab; installed by tools/art/install_art.py).
/// Any portrait with any class. Ids start at 1; a missing image falls back to a colored initial.
public enum Portraits {
    private struct Entry: Decodable { let id: Int; let name: String }
    private struct Manifest: Decodable { let portraits: [Entry] }

    private static let entries: [Entry] = {
        guard let url = Bundle.module.url(forResource: "portraits", withExtension: "json", subdirectory: "Portraits"),
              let data = try? Data(contentsOf: url),
              let manifest = try? JSONDecoder().decode(Manifest.self, from: data) else { return [] }
        return manifest.portraits.sorted { $0.id < $1.id }
    }()

    private static let cache = PortraitCache()

    /// Valid ids, in gallery order.
    public static var ids: [Int] { entries.isEmpty ? [1, 2, 3, 4] : entries.map(\.id) }
    public static var count: Int { ids.count }

    public static func name(_ id: Int) -> String {
        entries.first { $0.id == id }?.name ?? "Hero \(id)"
    }

    /// The portrait as a CGImage (320×320), or nil if it isn't installed.
    public static func cgImage(_ id: Int) -> CGImage? { cache.image(id) }

    /// Fallback / accent color per portrait (frames and the no-image case).
    public static func color(_ id: Int) -> Color {
        let colors = [Color(red: 0.95, green: 0.55, blue: 0.25), Color(red: 0.40, green: 0.65, blue: 0.95),
                      Color(red: 0.95, green: 0.80, blue: 0.30), Color(red: 0.70, green: 0.45, blue: 0.95)]
        return colors[abs(id - 1) % colors.count]
    }
}

/// Decodes each art PNG once (ImageIO works on iOS and macOS alike).
private final class ArtCache: @unchecked Sendable {
    private let lock = NSLock()
    private var images: [String: CGImage?] = [:]

    func image(_ file: String, in folder: String) -> CGImage? {
        lock.lock(); defer { lock.unlock() }
        let key = folder + "/" + file
        if let cached = images[key] { return cached }
        var image: CGImage?
        if let url = Bundle.module.url(forResource: file, withExtension: "png", subdirectory: folder),
           let source = CGImageSourceCreateWithURL(url as CFURL, nil) {
            image = CGImageSourceCreateImageAtIndex(source, 0, nil)
        }
        images[key] = image
        return image
    }
}

private let artCache = ArtCache()

private final class PortraitCache: @unchecked Sendable {
    func image(_ id: Int) -> CGImage? { artCache.image(String(format: "portrait_%02d", id), in: "Portraits") }
}

/// Monster sprites (art/monsters, art/castle_monsters, art/dungeon_extra_monsters, art/jungle_monsters; PixelLab), 256×256 with transparency, keyed by monster wire id.
/// Monsters without art keep the gray placeholder box.
public enum MonsterArt {
    public static func cgImage(wireID: UInt32) -> CGImage? { artCache.image("monster_\(wireID)", in: "Monsters") }
}

/// UI panels (art/ui, PixelLab) with their 9-slice borders in image pixels (art/ui/ui.json).
public enum UIArt {
    public static func branding(_ id: String) -> CGImage? { artCache.image(id, in: "Branding") }
    public struct NineSlice: Decodable, Sendable { public let left, right, top, bottom: CGFloat }
    private struct Entry: Decodable { let id: String; let nineSlice: NineSlice }
    private struct Manifest: Decodable { let ui: [Entry] }

    private static let slices: [String: NineSlice] = {
        guard let url = Bundle.module.url(forResource: "ui", withExtension: "json", subdirectory: "UI"),
              let data = try? Data(contentsOf: url),
              let manifest = try? JSONDecoder().decode(Manifest.self, from: data) else { return [:] }
        return Dictionary(uniqueKeysWithValues: manifest.ui.map { ($0.id, $0.nineSlice) })
    }()

    public static func cgImage(_ id: String) -> CGImage? { artCache.image(id, in: "UI") }
    /// Menu icons (art/icons), 128×128 with transparency.
    public static func icon(_ id: String) -> CGImage? { artCache.image(id, in: "Icons") }
    public static func nineSlice(_ id: String) -> NineSlice? { slices[id] }
}

/// A PixelLab frame stretched to fill its space; corners and borders keep their pixels (9-slice).
/// `pixelScale` = points per image pixel (0.5 = one image pixel per device pixel on a 2× screen).
public struct FramePanel: View {
    let id: String
    var pixelScale: CGFloat = 0.5

    public init(_ id: String, pixelScale: CGFloat = 0.5) { self.id = id; self.pixelScale = pixelScale }

    public var body: some View {
        if let cg = UIArt.cgImage(id), let s = UIArt.nineSlice(id) {
            Image(decorative: cg, scale: 1 / pixelScale)
                .resizable(capInsets: EdgeInsets(top: s.top * pixelScale, leading: s.left * pixelScale,
                                                 bottom: s.bottom * pixelScale, trailing: s.right * pixelScale),
                           resizingMode: .stretch)
                .interpolation(.none)
        } else {
            RoundedRectangle(cornerRadius: 8).fill(Palette.panel)
        }
    }
}

/// Room backgrounds (art/backgrounds, art/castle_rooms, art/dungeon_extra_rooms, art/jungle_rooms; PixelLab), 576×432, one per wing id ("fungal_cavern").
public enum BackgroundArt {
    public static func cgImage(wing: String) -> CGImage? { artCache.image("background_\(wing)", in: "Backgrounds") }
    /// The booth's backdrops (art/booth; plan 2026-12-04 Task 5): `hall` (registration), `bracket`, `champion`.
    public static func cgImage(booth: String) -> CGImage? { artCache.image("booth_\(booth)", in: "Backgrounds") }
}

/// Card pictures (art/cards; PixelLab), one per card, by balance id (`CardKind.pictureArt`: "card_cleave"). Nil until
/// the set is installed into Resources/Cards; the card then draws its stand-in.
public enum CardArt {
    public static func cgImage(cardID: String) -> CGImage? {
        cardID.isEmpty ? nil : artCache.image(CardKind.pictureArt(cardID: cardID), in: "Cards")
    }
}

/// A round portrait. Large sizes keep hard pixels; small chips are smoothed so faces stay readable.
public struct PortraitBadge: View {
    let id: Int
    let size: CGFloat

    public init(id: Int, size: CGFloat) { self.id = id; self.size = size }

    public var body: some View {
        Group {
            if let cg = Portraits.cgImage(id) {
                Image(decorative: cg, scale: 1)
                    .resizable()
                    .interpolation(size >= 120 ? .none : .medium)
                    .scaledToFill()
            } else {
                Text(String(Portraits.name(id).prefix(1)))
                    .font(.px(size: size * 0.45, .heavy))
                    .foregroundStyle(Palette.background)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Portraits.color(id))
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .overlay(Circle().stroke(Portraits.color(id).opacity(0.8), lineWidth: max(1, size / 30)))
        .accessibilityLabel(Self.spoken(id))
    }

    /// What VoiceOver says for the badge ("Arin portrait"); the booth scene's cards say it too (Task 11).
    static func spoken(_ id: Int) -> String { "\(Portraits.name(id)) portrait" }
}
