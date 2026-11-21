import Foundation

/// Bot skill levels a person can pick (the simulator's button-masher isn't one).
public enum BotLevel: String, CaseIterable, Sendable, Codable {
    case casual, good, expert

    public var title: String { rawValue.uppercased() }
    public var hint: String {
        switch self {
        case .casual: "slow, misses"
        case .good: "combos, saves"
        case .expert: "fast, sharp"
        }
    }
}

/// One bot move as a finger would make it (the shared `BotGesture`), for the touch dot and the card
/// lift. Times are `BotClock.nowMs()`: the finger lands at `startMs`, drags from `pressMs`, lets go at
/// `releaseMs`. LOOT, CATCH, INTERRUPT and CONTINUE are taps.
public struct BotGestureSnapshot: Equatable, Sendable, Identifiable {
    /// `interrupt`: a tap on the INTERRUPT button (`wireID` = balance `raid.interruptWireId`, `targetMonster` = the telegraphing monster).
    /// `continueRoom`: a tap on the room results' CONTINUE (`wireID` = the room index).
    public enum Kind: Sendable { case card, potion, loot, catchHeal, interrupt, continueRoom }
    public let id: Int
    public let kind: Kind
    /// A card's or potion's wire id; the loot id for `.loot`; the catch id for `.catchHeal`.
    public let wireID: UInt32
    public let targetMonster: Int?
    public let targetHero: Int?
    public let startMs: Int64
    public let pressMs: Int64
    public let releaseMs: Int64
    public let wobbleSeed: Int
    public let hit: Bool

    public init(id: Int, kind: Kind, wireID: UInt32, targetMonster: Int?, targetHero: Int?, startMs: Int64, pressMs: Int64,
                releaseMs: Int64, wobbleSeed: Int, hit: Bool) {
        self.id = id; self.kind = kind; self.wireID = wireID; self.targetMonster = targetMonster; self.targetHero = targetHero
        self.startMs = startMs; self.pressMs = pressMs; self.releaseMs = releaseMs; self.wobbleSeed = wobbleSeed; self.hit = hit
    }
}

/// A bot player over raw envelope bytes. RRNet can't link the shared Kotlin rules, so the app adapts
/// the shared `BotPlayer` to this (docs/superpowers/specs/2026-11-18-demo-bots-design.md).
@MainActor
public protocol BotEngine: AnyObject {
    /// Every envelope the host sends this seat.
    func onMessage(_ bytes: Data, nowMs: Int64)
    /// What the bot sends now: envelope bytes, on rr_ctrl (`ctrl`) or rr_live.
    func tick(nowMs: Int64) -> [(ctrl: Bool, bytes: Data)]
    /// Recent moves as finger gestures.
    var gestures: [BotGestureSnapshot] { get }
    /// Already seated (bot mode turned on at the table).
    func seated(slot: Int)
}

/// The bot's clock: monotonic milliseconds, shared by the engine and the screen.
public enum BotClock {
    public static func nowMs() -> Int64 { Int64(DispatchTime.now().uptimeNanoseconds / 1_000_000) }

    /// The bot clock at `date` (a TimelineView's `context.date`). Views must derive their time from the
    /// context, or SwiftUI sees nothing change between ticks and doesn't redraw.
    public static func ms(at date: Date) -> Int64 { nowMs() + Int64(date.timeIntervalSinceNow * 1000) }

    /// A small sideways wobble along a drag (0 at both ends), in screen fractions. Same as the shared `BotPlayer.wobble`.
    public static func wobble(seed: Int, t: Double) -> Double {
        let phase = Double(seed % 628) / 100
        return sin(t * 9.4 + phase) * 0.02 * sin(t * .pi)
    }
}

/// Bot mode settings, remembered until turned off. `joinCode` nil = the nearest table.
public struct BotSettings: Equatable, Sendable, Codable {
    public var level: BotLevel
    public var classID: String
    public var joinCode: String?

    public init(level: BotLevel, classID: String, joinCode: String?) {
        self.level = level; self.classID = classID; self.joinCode = joinCode
    }

    static let key = "botMode"
    static var saved: BotSettings? {
        UserDefaults.standard.data(forKey: key).flatMap { try? JSONDecoder().decode(BotSettings.self, from: $0) }
    }
    func save() { UserDefaults.standard.set(try? JSONEncoder().encode(self), forKey: Self.key) }
    static func clear() { UserDefaults.standard.removeObject(forKey: key) }
}
