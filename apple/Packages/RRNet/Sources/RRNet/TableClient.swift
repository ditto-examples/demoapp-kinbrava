@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRFormat
import RRProto
#if os(iOS)
import UIKit
#endif

/// One monster as the phone sees it.
public struct PlayerMonster: Sendable, Equatable, Identifiable {
    public var id: Int { index }
    public let index: Int
    public let wireID: UInt32
    public let hpPercent: Int
    /// Glowing weakness, nil while dark.
    public let glow: RaidElement?
    public let frozen: Bool
    public let poisoned: Bool
    public let marked: Bool
    /// The telegraphed ability it's winding up (wire id; 0 = none).
    public var ability: UInt32 = 0
    /// Ms until it lands when the State arrived (the rules' countdown: freeze pauses included).
    public var abilityMs = 0
    /// The whole wind-up (the sweep's full length).
    public var abilityWindupMs = 0
    /// The hero a charge is aimed at (slot); nil = every hero (a slam).
    public var abilityTarget: Int?
    /// The run's boss.
    public var boss = false
    public var alive: Bool { hpPercent > 0 }
    /// Winding up an ability right now.
    public var telegraphing: Bool { ability != 0 && alive }
}

/// A telegraph on this phone, from the host's Targeted (it buzzes; the countdown comes from the State).
public struct TargetedAlert: Sendable, Equatable, Identifiable {
    public let id: Int
    public let monsterIndex: Int
    /// The hit it would deal you uncountered.
    public let damage: Int
    /// The telegraph it belongs to, bound from the next State (0 = not seen yet).
    public var ability: UInt32 = 0
}

/// One Interrupt per run, one Cast per tap: after a tap the INTERRUPT button stays off until the host
/// settles it. A refusal (nothing to stop, knocked down) frees it again; after an OK it stays off until
/// a State shows it spent (States sent before the host spent it still say ready). A Cast whose answer
/// never comes (lost on a reconnect) frees it after `timeoutMs`, so the run's one Interrupt can't be
/// locked away. Twin of Android's `InterruptGate` (android/net, unit-tested there).
struct InterruptGate {
    /// How long a sent Interrupt may go unanswered before the button comes back.
    static let timeoutMs: Int64 = 2_000
    /// The Interrupt Cast in flight (nil = none).
    private(set) var pendingCastID: UInt32?
    private var sentAtMs: Int64 = 0
    var pending: Bool { pendingCastID != nil }

    /// A tap at `nowMs`: true (and remembered) if it may send now; false while one is in flight.
    mutating func trySend(castID: UInt32, nowMs: Int64) -> Bool {
        expire(nowMs)
        if pending { return false }
        pendingCastID = castID
        sentAtMs = nowMs
        return true
    }

    /// The host's answer to a Cast; only this gate's cast counts.
    mutating func onCastResult(castID: UInt32, ok: Bool) {
        if castID == pendingCastID && !ok { pendingCastID = nil }
    }

    /// Every State: once it shows the Interrupt spent, the State says "used" by itself; else the timeout runs.
    mutating func onState(interruptReady: Bool, nowMs: Int64) {
        if !interruptReady { pendingCastID = nil } else { expire(nowMs) }
    }

    mutating func reset() { pendingCastID = nil }

    private mutating func expire(_ nowMs: Int64) {
        if pending && nowMs - sentAtMs >= Self.timeoutMs { pendingCastID = nil }
    }
}

/// One seated hero as the phone sees it (yours included).
public struct PlayerHero: Sendable, Equatable, Identifiable {
    public var id: Int { slot }
    public let slot: Int
    public let classID: String
    public let portraitID: Int
    public let hp: Int
    public let maxHp: Int
    public let downMs: Int
    public let shielded: Bool
    public let guarded: Bool
    public let taunting: Bool
    /// Hero name (from the player's presence metadata, via the host); empty if not known yet.
    public var name: String = ""
    public var life: RaidHeroLife = .up
    /// The full revive window (for the red sweep); `downMs` is what's left.
    public var reviveWindowMs: Int = 0
    /// The phone is gone: protection bubble (no hits, clock paused).
    public var away = false
    /// While away: ms left in the bubble (0 = the card reads AWAY).
    public var shieldMs = 0
    /// The monster that hit this hero last (nil = none yet), for the damage number's color.
    public var hitBy: Int?
    /// This player's difficulty vote in the lobby (nil = none yet).
    public var vote: RaidDifficulty?
    /// A host bot (no phone): shown with a BOT tag.
    public var bot = false
    /// Can't act: unconscious or dead.
    public var down: Bool { life != .up }
    public var hpFraction: Double { maxHp == 0 ? 0 : Double(hp) / Double(maxHp) }
}

/// A potion in the State's loot: `takenBySlot` is who took it (nil while it's on the floor, or when the taker's seat is gone).
public struct TreasurePotion: Sendable, Equatable {
    public var lootID: Int
    public var itemID: UInt32
    public var claimed: Bool
    public var takenBySlot: Int?
}

/// What the phone shows of the room, from the host's State (10 Hz, rr_live).
public struct PlayerRaidView: Sendable, Equatable {
    public var monsters: [PlayerMonster] = []
    public var heroes: [PlayerHero] = []
    /// The potions nobody took yet (what a claim, or a bot, can still take).
    public var loot: [(lootID: Int, itemID: UInt32)] = []
    /// Every potion on a Treasure room's results, taken ones included (the TREASURE row labels each with its taker).
    public var treasure: [TreasurePotion] = []
    public var score = 0
    public var powerTenths = 0
    public var hand: [UInt32] = []
    /// Your belt potions (loot wire ids).
    public var belt: [UInt32] = []
    /// The room clock when the State arrived (ms before the monsters enrage).
    public var roomMsLeft = 0
    /// The room clock ran out: the monsters hit harder and faster until the room is cleared.
    public var enraged = false
    /// Your Interrupt for the run is unused.
    public var interruptReady = false
    public var receivedAt = Date()

    /// The monster winding up an ability (the room has at most one telegraph at a time).
    public var telegraph: PlayerMonster? { monsters.first(where: \.telegraphing) }

    /// Ms until `m`'s ability lands at `date`: the State's countdown, run on locally (not while it's frozen).
    public func abilityMsLeft(_ m: PlayerMonster, at date: Date = Date()) -> Int {
        let elapsed = m.frozen ? 0 : Int(max(0, date.timeIntervalSince(receivedAt)) * 1000)
        return max(0, m.abilityMs - elapsed)
    }

    /// The room clock at `date` (stopped once the room is cleared or the monsters enrage).
    public func roomMsLeft(at date: Date = Date()) -> Int {
        if cleared || enraged { return roomMsLeft }
        return max(0, roomMsLeft - Int(max(0, date.timeIntervalSince(receivedAt)) * 1000))
    }

    /// The first living monster (what a card with no target hits).
    public var monster: PlayerMonster? { monsters.first { $0.alive } ?? monsters.first }
    public var monsterWireID: UInt32? { monster?.wireID }
    public var monsterHpPercent: Int { monster?.hpPercent ?? 0 }
    public var glow: RaidElement? { monster?.glow }
    public var frozen: Bool { monster?.frozen ?? false }
    public var cleared: Bool { !monsters.isEmpty && monsters.allSatisfy { !$0.alive } }

    public static func == (a: PlayerRaidView, b: PlayerRaidView) -> Bool {
        a.monsters == b.monsters && a.heroes == b.heroes && a.loot.map(\.lootID) == b.loot.map(\.lootID) && a.treasure == b.treasure
            && a.score == b.score && a.powerTenths == b.powerTenths && a.hand == b.hand && a.belt == b.belt && a.receivedAt == b.receivedAt
            && a.roomMsLeft == b.roomMsLeft && a.enraged == b.enraged && a.interruptReady == b.interruptReady
    }
}

/// A heal to catch on this phone (CatchPrompt): swipe up or tap inside the window.
public struct PendingCatch: Sendable, Equatable, Identifiable {
    public let id: UInt32
    public let fromSlot: Int
    public let windowMs: Int
    public let receivedAt: Date
}

/// A monster hit (or tried to hit) this hero.
public struct HurtFeedback: Sendable, Equatable, Identifiable {
    public let id: Int
    public let text: String
    public let damage: Int
    public let protected: Bool
    public let knockedDown: Bool
    /// The client's feedback order, shared with `CastFeedback` (`FeedbackLine`).
    public var seq = 0
}

/// Feedback for the last cast (CastResult).
public struct CastFeedback: Sendable, Equatable, Identifiable {
    public let id: UInt32
    public let text: String
    public let good: Bool
    public let combo: Bool
    /// The client's feedback order, shared with `HurtFeedback` (`FeedbackLine`). Arena leaves it 0.
    public var seq = 0
}

/// A number or word shown on one party card or monster for a moment, so you can see a cast land:
/// a heal (+21), a hit (-18), a support card's name, a failed cast, or just a flash.
public struct Pop: Sendable, Equatable, Identifiable {
    public enum Target: Sendable, Equatable { case hero(slot: Int), monster(index: Int) }
    public enum Kind: Sendable, Equatable { case heal, damage, info, flash }
    public let id: Int
    public let target: Target
    public let text: String
    public let kind: Kind
    public let at: Date
    /// Damage on a hero: the monster that dealt it (its outline color), nil otherwise.
    public var source: Int? = nil
}

/// The Hello the hub sends first on each stream; updated on the main actor, read by the hub's task.
private final class HelloBox: @unchecked Sendable {
    private let lock = NSLock()
    private var envelope = RREnvelope()
    func set(_ e: RREnvelope) { lock.withLock { envelope = e } }
    func get() -> RREnvelope { lock.withLock { envelope } }
}

/// Player side: find the host by join code in `tables`, connect, send Hello, Cast and Aim.
@MainActor
@Observable
public final class TableClient {
    public enum Phase: Equatable {
        case idle
        case lookingUp(code: String)
        case connecting(host: String)
        case connected(slot: Int)
    }

    public var code: String {
        didSet {
            let cleaned = String(code.uppercased().filter { $0.isLetter }.prefix(4))
            if cleaned != code { code = cleaned }
        }
    }
    public private(set) var phase: Phase = .idle
    public private(set) var hostPeerKey: String?
    public private(set) var hub: StreamHub?
    public private(set) var error: String?

    private var ditto: Ditto?
    private var bootstrap: DittoBootstrap?
    /// True while the transports were set by the host (not by this phone's own picker).
    public private(set) var transportsSetByHost = false
    private var hostLostSince: Date?
    private var watchdog: Task<Void, Never>?
    /// After a table-wide switch, a phone that can't reach the host for this long goes back to All.
    static let revertAfter: TimeInterval = 8
    private var subscription: DittoSyncSubscription?
    private var observer: DittoStoreObserver?
    private var consumer: Task<Void, Never>?
    private var aimLoop: Task<Void, Never>?
    private var playerID: Data
    /// This install's player id (Hello / ArenaHello player_id).
    public var playerIDData: Data { playerID }
    private let helloBox = HelloBox()

    /// Raid choices, picked before joining (remembered).
    public var classID: String { didSet { UserDefaults.standard.set(classID, forKey: "classID"); updateHello(resend: true) } }
    public var portraitID: Int { didSet { UserDefaults.standard.set(portraitID, forKey: "portraitID"); updateHello(resend: true) } }
    /// The selected hero (`HeroCharacter.id` and name), set by the app: Hello carries the id for the host's run record.
    public var heroID: String = "" { didSet { if heroID != oldValue { updateHello(resend: true) } } }
    public var heroName: String = ""
    // Event stats (spec project 2): this phone's claim code for the run stays here; only its hash goes in Hello.
    private let claimBook = ClaimBook()
    private var hashCache: (code: String, hash: String)?
    /// The code being hashed off the main actor right now.
    private var hashing: String?
    /// No hashing before `attach` (the hero's didSets run at launch, maybe in saved bot mode).
    private var hashingAllowed = false
    /// The run whose start this phone has noted (claim code saved with the row), until the lobby.
    private var runNoted = false
    /// A fresh code was made at the results: say Hello again in the lobby so the host has the new hash.
    private var helloStale = false
    /// This phone's run totals from the latest room results (its local copy of the row).
    private var myRunStats: RRHeroStats?
    public private(set) var catalog: RaidCatalog?
    public private(set) var raid: PlayerRaidView?
    public private(set) var lastResult: CastFeedback?
    public private(set) var roomIndex: Int?
    public private(set) var roomKind: RaidRoomKind = .normal
    /// The wing (balance id, "fungal_cavern") the host draws this room in, from PhaseChange: the phone's monster panel shows
    /// the same background (`BackgroundArt`). Keeps the last known wing (`RoomBackdrop`); "" before the first.
    public private(set) var roomWing = ""
    /// Rooms in the run, the boss room included (PhaseChange.room_count; 0 = unknown).
    public private(set) var roomCount = 0
    /// The last telegraph the host warned this phone about (Targeted).
    public private(set) var lastTargeted: TargetedAlert?
    /// An Interrupt was sent and the host hasn't settled it yet: the button stays off (`InterruptGate`).
    public var interruptPending: Bool { interruptGate.pending }
    private var interruptGate = InterruptGate()
    public private(set) var pendingCatch: PendingCatch?
    public private(set) var lastHurt: HurtFeedback?
    /// The raid's difficulty (from the host's PhaseChange).
    public private(set) var difficulty: RaidDifficulty?
    /// The host fixed the difficulty (System Configuration): votes don't count (PhaseChange.difficulty_set_by_host).
    public private(set) var difficultySetByHost = false
    /// A hidden run chosen for the next run or this one ("ditto_office"; PhaseChange.special_run), "" for a normal run.
    public private(set) var specialRun = ""
    /// The table's event name and label, from the host's `tables` document (empty when the host has no event).
    public private(set) var hostEvent = TableEvent()
    /// This phone's System Configuration (event, GRAPHICS); `RR_EVENT` / `RR_EFFECTS` win for this launch without being saved.
    public private(set) var settings = SettingsStore(key: PhoneSettings.key, fallback: PhoneSettings()) {
        PhoneSettings.applyLaunchSwitches(&$0, environment: ProcessInfo.processInfo.environment)
    }
    /// The event this phone is playing in: the host's at a table that has one, else this phone's own.
    public var eventName: String? {
        if hostPeerKey != nil, let name = hostEvent.eventName { return name }
        return settings.effective.event.eventName
    }
    /// "Table 4 · DevCon" for the lobby (nil when the host shares neither).
    public var tableEventText: String? { TableEventLabel.text(table: hostEvent.tableLabel, event: hostEvent.eventName) }

    /// Event mode and name from the System Configuration screen (saved).
    public func setEvent(_ event: EventSettings) {
        guard event != settings.effective.event else { return }
        settings.update { $0.event = event }
    }

    /// GRAPHICS from the System Configuration screen: saved and applied at once (the duel re-reads its level). Compared
    /// with what is saved and what is in force, so a tap that equals a one-launch `RR_EFFECTS` still gets saved.
    public func setEffects(_ choice: EffectsChoice) {
        if choice != settings.saved.effects || choice != settings.effective.effects { settings.update { $0.effects = choice } }
        GraphicsSetting.choice = choice
    }

    /// SOUND from the System Configuration screen: saved and applied at once (the same rule as `setEffects`).
    public func setSound(_ sound: SoundSettings) {
        if sound != settings.saved.sound || sound != settings.effective.sound { settings.update { $0.sound = sound } }
        SoundPlayer.shared.apply(settings.effective.sound)
    }
    /// Set when the raid is over (lost, or ended by the host) until the host goes back to the lobby.
    public private(set) var results: RaidResults?
    /// This phone's prize code for the run that just ended (its row kept on this phone), until the lobby; nil for a
    /// run played as a bot or one this phone didn't see start. The results screen shows it once a record holds it.
    public private(set) var lastRunClaim: LocalClaim?
    /// The room results the host sent (RoomResults), until the next room starts; after the boss, into VICTORY.
    private var resultsMessage: (message: RRRoomResults, at: Date)?
    /// CONTINUE: one per room, none late or for the boss room (`ContinueGate`).
    private var continueGate = ContinueGate()
    /// The room results screen with each seat's name and portrait from the latest State; nil while a room is fought.
    public var roomResults: RoomResultsBoard? {
        guard let (r, at) = resultsMessage else { return nil }
        let heroes = raid?.heroes ?? []
        return RoomResultsBoard(
            roomIndex: Int(r.roomIndex), kind: RaidRoomKind(proto: r.roomKind), wingName: catalog?.wingName(RaidSnapshot.wingID(r.wing)) ?? "",
            roomCount: Int(r.roomCount), roomPoints: Int(r.roomPoints), score: Int(r.score), roomMs: Int(r.roomMs), runMs: Int(r.runMs),
            combos: Int(r.combos), runCombos: Int(r.runCombos),
            rows: r.heroes.map { h in
                let seat = heroes.first { $0.slot == Int(h.slot) }
                func stats(_ s: RRHeroStats) -> RaidHeroStats { RaidHeroStats(damage: Int(s.damage), healing: Int(s.healing), saves: Int(s.saves)) }
                return RoomResultsBoard.Row(slot: Int(h.slot), name: seat?.name ?? "", portraitID: seat?.portraitID ?? 1,
                                            classID: seat?.classID ?? "warrior", className: seat.map { RaidCatalog.className($0.classID, in: catalog) } ?? "",
                                            bot: seat?.bot ?? false,
                                            room: stats(h.room), run: stats(h.run), continued: h.continued, away: h.away)
            },
            ready: Int(r.ready), needed: Int(r.needed), msLeft: Int(r.msLeft), lastRoom: r.lastRoom, receivedAt: at)
    }
    /// Between rooms (results up, not the boss room's): cards, potions and Interrupt are off; the host refuses them. A
    /// Treasure room's potions are claimed here (`claimLoot`).
    public var betweenRooms: Bool { continueGate.betweenRooms }
    /// The CONTINUE button is live (this phone hasn't continued yet).
    public var canContinue: Bool { continueGate.canContinue }
    /// This phone continued: "Waiting for others…".
    public var continueWaiting: Bool { continueGate.waiting }
    /// The power the next room started with (balance `raid.betweenRoomPower`, up to the max), shown as "+6" on the power bar.
    public private(set) var powerRefill: (amount: Int, at: Date)?
    /// Your power (tenths) when the results opened: the host holds it there until the next room.
    private var heldPowerTenths = 0
    /// Recent pops (the last 2 s); each card and monster shows its own.
    public private(set) var pops: [Pop] = []
    private var nextPopID = 1
    private var lastHeroHp: [Int: (hp: Int, maxHp: Int)] = [:]
    private var lastMonsterHp: [Int: Int] = [:]
    private var nextHurtID = 1
    /// Orders hits and cast results for the single feedback line (`FeedbackLine`).
    private var nextFeedbackSeq = 1
    private func feedbackSeq() -> Int { defer { nextFeedbackSeq += 1 }; return nextFeedbackSeq }
    /// The squeezed layout's single line: whichever came last, the hit on you or your cast result.
    public var latestFeedback: FeedbackLine? { FeedbackLine.latest(hurtSeq: lastHurt?.seq, castSeq: lastResult?.seq) }
    /// This phone's seat, from Welcome.
    public var mySlot: Int? { if case .connected(let s) = phase { return s } else { return nil } }
    public var me: PlayerHero? { raid?.heroes.first { $0.slot == mySlot } }
    public var teammates: [PlayerHero] { raid?.heroes.filter { $0.slot != mySlot } ?? [] }
    /// A seat's player-facing name: the hero name, else the class name (`PlayerLabel`); never "P<n>".
    public func playerName(slot: Int) -> String {
        let hero = raid?.heroes.first { $0.slot == slot }
        return PlayerLabel.name(name: hero?.name, classTitle: hero.map { RaidCatalog.className($0.classID, in: catalog) })
    }
    /// Seated in a raid in progress (a room has started; the results aren't up).
    public var inRaid: Bool { mySlot != nil && results == nil && (roomIndex != nil || raid?.monsterWireID != nil) }
    /// Starts at a random value so a restarted app never reuses a recent cast id (the host dedupes by id).
    private var nextCastID = UInt32.random(in: 1...0x3FFF_FFFF)
    /// A cast in flight: a card, or a belt potion (`item`, with `card` nil).
    private struct PendingCast { let card: RaidCard?; let item: UInt32?; let monster: Int?; let heroSlot: Int?; var interrupt = false }
    private var pendingCasts: [UInt32: PendingCast] = [:]
    private var aimCard: UInt32 = 1
    // Bot mode (docs/superpowers/specs/2026-11-18-demo-bots-design.md).
    /// On: this phone plays by itself; nil = off.
    public private(set) var bot: BotSettings?
    /// The bot's recent moves, for the touch dot and the card lift.
    public private(set) var botGestures: [BotGestureSnapshot] = []
    /// Makes the engine (over the shared C++ `BotPlayer`, NativeRaidBot.swift).
    public var botFactory: ((BotLevel, String) -> BotEngine)?
    private var botEngine: BotEngine?
    /// My hero's Raid sounds (game sound plan 4): the shared detector over my feedback messages and State.
    private let raidSounds = RaidSoundFeed()
    /// The host `raidSounds` follows: a Welcome from another host starts it over (the same host's re-welcome doesn't).
    private var raidSoundHost: String?
    /// The detector's clock: monotonic ms (tests may drive it).
    var raidSoundClock: () -> Int64 = { BotClock.nowMs() }
    private var botLoop: Task<Void, Never>?
    private var lastJoinTry: Int64 = 0
    /// Hosts that turned this phone away (raid in progress), and when: "nearest" tries others first.
    private var refusedBy: [String: Int64] = [:]
    /// Each host's last `JOIN_REFUSAL_TOURNAMENT` (`BotClock` ms): bot mode leaves that host alone for a minute, and waits
    /// only while every table it could join is held (`TableChoice.botJoinDue`, fix6). Cleared when bot mode starts.
    private var tournamentRefusedBy: [String: Int64] = [:]
    /// The hosts of the open tables bot mode saw last (`joinNearest`'s list, or the join code's tables).
    private var botHosts: Set<String> = []

    // Aim state, sent at 15 Hz while dragging (docs/02-technical-architecture.md, "Network ticks").
    private var aimPoint: (x: Float, y: Float)?
    private var stopsToSend = 0

    public init() {
        let defaults = UserDefaults.standard
        // RR_JOIN_CODE (debug/test runs) overrides the remembered code.
        code = ProcessInfo.processInfo.environment["RR_JOIN_CODE"] ?? defaults.string(forKey: "lastJoinCode") ?? ""
        classID = ProcessInfo.processInfo.environment["RR_CLASS"] ?? defaults.string(forKey: "classID") ?? "warrior"
        // First launch: a random portrait, so a table of new players doesn't all look the same.
        let saved = defaults.integer(forKey: "portraitID")
        portraitID = Portraits.ids.contains(saved) ? saved : (Portraits.ids.randomElement() ?? 1)
        if let id = defaults.data(forKey: "playerID") {
            playerID = id
        } else {
            let id = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
            defaults.set(id, forKey: "playerID")
            playerID = id
        }
    }

    public func attach(bootstrap: DittoBootstrap, catalog: RaidCatalog) {
        // The app's GRAPHICS choice for the duel (here, not in init, so a client built by a test leaves the global alone).
        GraphicsSetting.choice = settings.effective.effects
        SoundPlayer.shared.apply(settings.effective.sound)
        guard let ditto = bootstrap.ditto, self.ditto == nil else { return }
        self.ditto = ditto
        self.bootstrap = bootstrap
        self.catalog = catalog
        let hub = StreamHub(ditto: ditto, role: .player)
        // Saved bot mode: no claim code (startBot below says Hello without one); otherwise hash this run's code now
        // (off the main actor; Hello goes out without a hash until it's ready, then again with it).
        hashingAllowed = true
        if BotSettings.saved == nil || botFactory == nil { updateHello(resend: false) }
        let box = helloBox
        hub.helloProvider = { _ in box.get() }
        self.hub = hub
        consumer = Task { [weak self] in
            for await message in hub.messages { self?.handle(message) }
        }
        do {
            // Subscribe to the whole event (sync-subscriptions skill: SELECT *, one collection,
            // stable query); pick the table by join code with a local observer instead.
            subscription = try ditto.sync.registerSubscription(
                query: "SELECT * FROM tables WHERE _id.eventId = :eventId",
                arguments: ["eventId": TableHost.eventID]
            )
        } catch {
            self.error = "Subscription failed: \(error.localizedDescription)"
        }
        if let saved = BotSettings.saved, botFactory != nil { startBot(saved) }
        // Only the `RR_JOIN_CODE` switch joins at launch. A remembered code just fills the CODE field: every launch opens
        // on the Main screen (MainMenu), and the player taps RAID, then JOIN.
        else if ProcessInfo.processInfo.environment["RR_JOIN_CODE"] != nil, code.count == 4 { join() }
        watchdog = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                await self?.checkHostReachable()
                self?.repickTable()
            }
        }
    }

    private func updateHello(resend: Bool) {
        var hello = RREnvelope()
        hello.hello.playerID = playerID
        hello.hello.heroClass = catalog?.heroClass(classID)?.heroClass
            ?? RaidClass(id: classID, name: classID, powerName: "").heroClass
        hello.hello.protocolVersion = StreamHub.protocolVersion
        hello.hello.portraitID = UInt32(portraitID)
        hello.hello.heroID = heroID
        hello.hello.botMode = bot != nil
        // Bots get no code (bot mode included): their rows are saved but never ranked.
        hello.hello.codeHash = bot == nil ? currentCodeHash() : ""
        helloBox.set(hello)
        // Changing class or portrait at the table: say Hello again so the host reseats us.
        if resend, let hub, let host = hostPeerKey {
            hub.send(hello, to: host, on: .ctrl)
        }
    }

    /// The claim code hash a tournament match's `TourneyHello.code_hash` carries (hex; plan Decision 9: logged only):
    /// as Hello's, "" in bot mode or while it is being worked out (the next call has it).
    public func claimCodeHash() -> String { bot == nil ? currentCodeHash() : "" }

    /// The hash of the claim code for this (or the next) run, or "" while it's being worked out. The code is made and
    /// kept on this phone (`ClaimBook`). Hashing (50,000 rounds of SHA-256) runs once per code in a detached task, never
    /// on the main actor; when it's done, Hello is updated and sent again (the host keeps the latest hash, and a Hello
    /// without one never clears it: `RunSeatState`).
    private func currentCodeHash() -> String {
        guard hashingAllowed else { return "" }
        let code = claimBook.nextCode
        if let hashCache, hashCache.code == code { return hashCache.hash }
        if hashing != code {
            hashing = code
            Task.detached(priority: .userInitiated) { [weak self] in
                let start = DispatchTime.now().uptimeNanoseconds
                let hash = Stats.ClaimCode.digest(of: code) ?? ""
                let ms = Double(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000
                AppLog.log("stats: claim code hashed in \(String(format: "%.1f", ms)) ms (main thread: \(Thread.isMainThread))")
                await self?.hashReady(code: code, hash: hash)
            }
        }
        return ""
    }

    private func hashReady(code: String, hash: String) {
        if hashing == code { hashing = nil }
        guard code == claimBook.nextCode, bot == nil else { return }
        hashCache = (code, hash)
        ClaimHashes.shared.put(code, hash) // the results screen and MY CODES reuse it
        updateHello(resend: true)
    }

    /// The run started (first room phase): the claim code is committed to this run and saved on this phone with its
    /// row, so a player who leaves early still has it. A bot uses the code up without saving it (bots get no code). A
    /// fresh code (the old one belongs to another run) means a new Hello.
    private func noteRunStarted(runID: String) {
        guard !runNoted else { return }
        runNoted = true
        let before = claimBook.nextCode
        let entry = claimBook.startRun(runId: runID, keep: bot == nil, hostCode: hostPeerKey.flatMap { hub?.deviceCode($0) } ?? "",
                                       heroId: heroID, characterName: heroName, classId: classID, portraitId: portraitID,
                                       eventName: eventName, tableLabel: hostEvent.tableLabel, atMs: Int64(Date().timeIntervalSince1970 * 1000))
        if entry != nil { AppLog.log("stats: run \(runID.isEmpty ? "(no id)" : runID) started, claim code kept on this phone") }
        if claimBook.nextCode != before { updateHello(resend: true) }
    }

    /// The run's results: this phone's copy of its row gets them, and the next run gets a fresh code (also after a run
    /// played as a bot, so its code is never reused).
    private func noteRunFinished(_ phase: RRPhaseChange) {
        let outcome = phase.outcome == .victory ? "won" : (phase.outcome == .ended ? "ended" : "lost")
        let stats = myRunStats
        let before = claimBook.nextCode
        let done = claimBook.finishRun(runId: phase.runID, outcome: outcome, score: Int(phase.score), damage: stats.map { Int($0.damage) },
                                       healing: stats.map { Int($0.healing) }, saves: stats.map { Int($0.saves) })
        if let done {
            lastRunClaim = done
            AppLog.log("stats: run \(phase.runID.isEmpty ? "(no id)" : phase.runID) \(outcome), score \(phase.score); claim code kept on this phone")
        }
        guard claimBook.nextCode != before else { return }
        updateHello(resend: false) // starts hashing the next run's code; it goes to the host once it's back in the lobby
        helloStale = true
    }

    // MARK: Casting

    /// Cast a card (Cast on rr_ctrl; the host answers with CastResult). Attacks go at
    /// `monster` (nil = the first living one); teammate cards at `heroSlot` (nil = yourself).
    public func cast(_ card: RaidCard, monster: Int? = nil, heroSlot: Int? = nil, castID fixedID: UInt32? = nil) {
        guard let hub, let host = hostPeerKey, !betweenRooms else { return }
        let castID = fixedID ?? nextCastID
        if fixedID == nil { nextCastID &+= 1 }
        var envelope = RREnvelope()
        envelope.cast.castID = castID
        envelope.cast.cardID = card.wireID
        if card.isAttack {
            if let monster { envelope.cast.target.monsterIndex = UInt32(monster) }
        } else if let heroSlot {
            envelope.cast.target.heroSlot = UInt32(heroSlot)
        }
        if hub.send(envelope, to: host, on: .ctrl) { pendingCasts[castID] = PendingCast(card: card, item: nil, monster: monster, heroSlot: heroSlot) }
    }

    /// Spend the run's Interrupt on `monster`'s telegraph: a Cast with the reserved Interrupt wire id
    /// (balance `raid.interruptWireId`). The host refuses it with no telegraph up, a second time, or while you're down.
    public func interrupt(monster: Int, castID fixedID: UInt32? = nil) {
        guard let hub, let host = hostPeerKey, let wire = catalog?.interruptWireID, wire != 0, !betweenRooms else { return }
        let castID = fixedID ?? nextCastID
        if fixedID == nil { nextCastID &+= 1 }
        // A double tap sends one Cast: the second would be refused and overwrite "INTERRUPTED!".
        guard interruptGate.trySend(castID: castID, nowMs: BotClock.nowMs()) else { return }
        var envelope = RREnvelope()
        envelope.cast.castID = castID
        envelope.cast.cardID = wire
        envelope.cast.target.monsterIndex = UInt32(monster)
        if hub.send(envelope, to: host, on: .ctrl) {
            pendingCasts[castID] = PendingCast(card: nil, item: nil, monster: monster, heroSlot: nil, interrupt: true)
        } else {
            interruptGate.reset()
        }
    }

    /// Your difficulty pick in the lobby; the host applies the majority (a tie goes to the easier).
    public func voteDifficulty(_ difficulty: RaidDifficulty) {
        guard let hub, let host = hostPeerKey else { return }
        var envelope = RREnvelope()
        envelope.difficultyVote.difficulty = difficulty.proto
        hub.send(envelope, to: host, on: .ctrl)
    }

    /// Use a belt potion on `heroSlot` (nil = yourself). It travels as a Cast with the potion's loot
    /// wire id; the host answers with CastResult like a card.
    public func useItem(_ itemWireID: UInt32, heroSlot: Int?, castID fixedID: UInt32? = nil) {
        guard let hub, let host = hostPeerKey, !betweenRooms else { return }
        let castID = fixedID ?? nextCastID
        if fixedID == nil { nextCastID &+= 1 }
        var envelope = RREnvelope()
        envelope.cast.castID = castID
        envelope.cast.cardID = itemWireID
        if let heroSlot, heroSlot != mySlot { envelope.cast.target.heroSlot = UInt32(heroSlot) }
        if hub.send(envelope, to: host, on: .ctrl) { pendingCasts[castID] = PendingCast(card: nil, item: itemWireID, monster: nil, heroSlot: heroSlot) }
    }

    /// Answer the heal catch: `accuracy` 0…1 (1 = perfect timing).
    public func answerCatch(success: Bool, accuracy: Double) {
        guard let hub, let host = hostPeerKey, let pending = pendingCatch else { return }
        var envelope = RREnvelope()
        envelope.catchResult.catchID = pending.id
        envelope.catchResult.success = success
        envelope.catchResult.accuracy = Float(min(max(accuracy, 0), 1))
        hub.send(envelope, to: host, on: .ctrl)
        pendingCatch = nil
    }

    /// Tap a potion on a Treasure room's results screen (the TREASURE row; bots too); the host gives it to the first
    /// tap it receives. Potions only lie there between rooms, so this works between rooms.
    public func claimLoot(_ lootID: Int) {
        guard let hub, let host = hostPeerKey else { return }
        var envelope = RREnvelope()
        envelope.itemClaim.itemID = UInt32(lootID)
        envelope.itemClaim.tapTimeMs = Int64(Date().timeIntervalSince1970 * 1000)
        hub.send(envelope, to: host, on: .ctrl)
    }

    /// CONTINUE on the room results (a bot's tap names its room): one ContinueRoom per room, on rr_ctrl.
    public func continueRoom(roomIndex: Int? = nil) {
        guard let hub, let host = hostPeerKey, let room = continueGate.trySend(roomIndex: roomIndex) else { return }
        var envelope = RREnvelope()
        envelope.continueRoom.roomIndex = UInt32(room)
        if !hub.send(envelope, to: host, on: .ctrl) { continueGate.onWelcome() } // not sent: the button comes back
    }

    /// Power right now: last State plus the refill since (the host's number wins on the next State). Between rooms
    /// the host holds power still, so the bar does too.
    public func predictedPower(at date: Date = Date()) -> Double {
        guard let raid, let catalog else { return 0 }
        if betweenRooms { return min(Double(catalog.powerMax), Double(raid.powerTenths) / 10) }
        let elapsed = max(0, date.timeIntervalSince(raid.receivedAt))
        return min(Double(catalog.powerMax), Double(raid.powerTenths) / 10 + elapsed * Double(catalog.refillPerSecond))
    }

    // MARK: Bot mode

    /// Bot mode on: this phone plays by itself with the shared bot. It joins `joinCode` (nil = the
    /// nearest table) and, if turned away (raid in progress), tries again every few seconds until the
    /// table is back in its lobby. Remembered until `stopBot()`.
    /// `remember` false (the `RR_AUTOPLAY` switch): bot mode for this launch only, the saved choice is untouched.
    public func startBot(_ settings: BotSettings, remember: Bool = true) {
        guard let botFactory else { return }
        var settings = settings
        // Turned on mid-raid: the host keeps this seat's hero, so the bot plays that class.
        if inRaid, let seated = me?.classID { settings.classID = seated }
        if remember { settings.save() }
        if classID != settings.classID { classID = settings.classID }
        let engine = botFactory(settings.level, settings.classID)
        if let mySlot { engine.seated(slot: mySlot) }
        botEngine = engine
        bot = settings
        updateHello(resend: true) // bot mode: no claim code, the row counts as a bot
        error = nil
        lastJoinTry = 0
        tournamentRefusedBy = [:] // a refusal seen before bot mode (a person's join) doesn't hold it off
        botHosts = []
        botLoop?.cancel()
        botLoop = Task { [weak self] in
            while !Task.isCancelled {
                self?.botStep()
                try? await Task.sleep(nanoseconds: 33_000_000)
            }
        }
    }

    /// Bot mode off: back to a phone a person plays (still at the table).
    public func stopBot() {
        BotSettings.clear()
        botLoop?.cancel()
        botLoop = nil
        botEngine = nil
        bot = nil
        botGestures = []
        endAim()
        updateHello(resend: true)
    }

    private func botStep() {
        guard let engine = botEngine, let settings = bot else { return }
        let now = BotClock.nowMs()
        for out in engine.tick(nowMs: now) { routeBot(out.bytes) }
        let g = engine.gestures
        if g != botGestures { botGestures = g }
        // A nearest-table bot keeps its 6 s cadence: `joinNearest` re-reads the tables and leaves held tournament hosts
        // out itself, so a Raid table that appears during a hold is joined at once (hw7). Only a code bot waits out the hold.
        let holdHosts = settings.joinCode == nil ? [] : botHosts
        if phase == .idle, TableChoice.botJoinDue(nowMs: now, lastTryMs: lastJoinTry, hosts: holdHosts,
                                                  tournamentRefusedAtMs: tournamentRefusedBy) {
            lastJoinTry = now
            if let code = settings.joinCode { self.code = code; join() } else { joinNearest() }
        }
    }

    /// One envelope from the bot, sent through this client's own calls so the screen reacts as to a finger.
    private func routeBot(_ bytes: Data) {
        guard let e = try? RREnvelope(serializedBytes: bytes) else { return }
        switch e.body {
        case .aim(let aim):
            if aim.cardID == 0 { if aimPoint != nil { endAim() } } else { self.aim(x: Double(aim.x), y: Double(aim.y), card: aim.cardID) }
        case .cast(let c):
            var monster: Int?, hero: Int?
            switch c.target.kind {
            case .monsterIndex(let i): monster = Int(i)
            case .heroSlot(let s): hero = Int(s)
            case nil: break
            }
            guard let catalog else { return }
            if c.cardID == catalog.interruptWireID, catalog.interruptWireID != 0 { interrupt(monster: monster ?? 0, castID: c.castID) }
            else if let card = catalog.card(c.cardID) {
                SoundPlayer.shared.cue("ui.card.cast") // the bot's drop (a person's plays in the screen's drag code)
                cast(card, monster: monster, heroSlot: hero, castID: c.castID)
            }
            else if catalog.lootNames[c.cardID] != nil { useItem(c.cardID, heroSlot: hero, castID: c.castID) }
        case .catchResult(let r):
            answerCatch(success: r.success, accuracy: Double(r.accuracy))
        case .continueRoom(let c):
            continueRoom(roomIndex: Int(c.roomIndex))
        case .itemClaim(let claim):
            claimLoot(Int(claim.itemID))
        default:
            break
        }
    }

    /// The nearest open table: one whose host this phone is connected to directly (else any host it
    /// can reach), the most recently updated. Joins it by its code.
    private func joinNearest() {
        guard let ditto else { return }
        Task { [weak self] in
            let graph = ditto.presence.graph
            let local = graph.localPeer.peerKey
            let direct = Set(([graph.localPeer] + graph.remotePeers).flatMap(\.connections).compactMap { c -> String? in
                c.peer1 == local ? c.peer2 : (c.peer2 == local ? c.peer1 : nil)
            })
            let reachable = Set(graph.remotePeers.map(\.peerKey))
            guard let result = try? await ditto.store.execute(
                query: "SELECT * FROM tables WHERE _id.eventId = :eventId AND status = 'open'",
                arguments: ["eventId": TableHost.eventID]) else { return }
            let tables: [(host: String, code: String, updated: String)] = result.items.compactMap { item in
                let v = item.value
                guard let host = (v["hostPeerKey"] ?? nil) as? String, let code = (v["joinCode"] ?? nil) as? String,
                      code.count == 4, reachable.contains(host) else { return nil }
                return (host, code, ((v["updatedAt"] ?? nil) as? String) ?? "")
            }
            // A table in its lobby first: skip hosts that turned us away in the last 30 s (raid in
            // progress) while there's another; then direct links, then the newest. A host running a PvP tournament
            // that refused us is left out for a minute (fix6, `TableChoice.tournamentHeld`).
            let now = BotClock.nowMs()
            guard let self else { return }
            self.botHosts = Set(tables.map(\.host))
            let held = TableChoice.tournamentHeld(self.tournamentRefusedBy, nowMs: now)
            let refusedAt = self.refusedBy
            let refused = { (host: String) -> Bool in refusedAt[host].map { now - $0 < 30_000 } ?? false }
            let best = tables.filter { !held.contains($0.host) }.sorted { a, b in
                let ar = refused(a.host), br = refused(b.host)
                if ar != br { return !ar }
                let ad = direct.contains(a.host), bd = direct.contains(b.host)
                return ad != bd ? ad : a.updated > b.updated
            }.first
            guard let best, self.phase == .idle else { return }
            self.code = best.code
            self.join()
        }
    }

    /// This phone's own transport picker.
    public func setLocalTransports(_ mode: TransportMode) {
        setLocalTransports(TransportSet(mode))
    }

    /// The player's own choice from the network sheet: saved, and applied to Ditto now.
    public func setLocalTransports(_ set: TransportSet) {
        transportsSetByHost = false
        set.save()
        Task { await bootstrap?.setTransports(set) }
    }

    /// Safety net for the demo: a table switch to a mode this phone can't use (e.g. P2P Wi-Fi
    /// on Android with an Apple host) must not strand it. Back to All after 8 s without the host.
    private func checkHostReachable() async {
        guard transportsSetByHost, let bootstrap, let host = hostPeerKey, let hub else { hostLostSince = nil; return }
        let reachable = hub.state.peers.contains { $0.peerKey == host && $0.openTopics.contains(.ctrl) }
        if reachable { hostLostSince = nil; return }
        let since = hostLostSince ?? Date()
        hostLostSince = since
        if Date().timeIntervalSince(since) >= Self.revertAfter, bootstrap.status.transportSet != TransportSet.saved {
            AppLog.log("host unreachable for \(Int(Self.revertAfter)) s after a table switch; transports back to this phone's own setting")
            transportsSetByHost = false
            hostLostSince = nil
            await bootstrap.setTransports(TransportSet.saved) // back to the player's own choice
        }
    }

    public func join() {
        guard let ditto, code.count == 4 else { return }
        UserDefaults.standard.set(code, forKey: "lastJoinCode")
        observer?.cancel()
        tableCandidates = nil
        phase = .lookingUp(code: code)
        let code = self.code
        do {
            observer = try ditto.store.registerObserver(
                query: "SELECT * FROM tables WHERE _id.eventId = :eventId AND joinCode = :code AND status = 'open'",
                arguments: ["eventId": TableHost.eventID, "code": code]
            ) { @Sendable [weak self] result in
                // Every open table with this code (TableChoice picks one: a host in presence first). The chosen
                // table's event name and table label come along (System Configuration; "" = none).
                let tables = result.items
                    .map { item -> (candidate: TableChoice.Candidate, event: TableEvent) in
                        let v = item.value
                        return (TableChoice.Candidate(host: (v["hostPeerKey"] ?? nil) as? String ?? "", updatedAt: (v["updatedAt"] ?? nil) as? String ?? ""),
                                TableEvent(eventName: (v["eventName"] ?? nil) as? String, tableLabel: (v["tableLabel"] ?? nil) as? String))
                    }
                    .filter { !$0.candidate.host.isEmpty }
                Task { @MainActor [weak self] in
                    guard let self, code == self.code else { return }
                    let options = tables.map { TableOption(candidate: $0.candidate, event: $0.event) }
                    self.tableCandidates = (code, options)
                    self.applyChoice(code: code, options)
                }
            }
        } catch {
            self.error = "Lookup failed: \(error.localizedDescription)"
        }
    }

    /// CLEAR PLAYERS FROM DEVICE (after `CharacterRoster.removeAll` wrote a fresh id): use the new player id from
    /// now on (Hello, Arena) and forget the join code, so the next person can't walk back into the old seat.
    /// Call it after `leave()`.
    public func resetPlayer() {
        if let id = UserDefaults.standard.data(forKey: PlayerReset.playerIDKey) { playerID = id }
        code = ""
        updateHello(resend: false)
    }

    public func leave() {
        observer?.cancel()
        observer = nil
        tableCandidates = nil
        hub?.disconnect()
        hostPeerKey = nil
        phase = .idle
        // Left mid-run: that run keeps its code; the next one gets a fresh code.
        let before = claimBook.nextCode
        claimBook.leftRun()
        if claimBook.nextCode != before { updateHello(resend: false) }
        runNoted = false
        lastRunClaim = nil
        myRunStats = nil
        // A fresh start for the next table.
        raid = nil
        roomIndex = nil
        lastResult = nil
        lastHurt = nil
        results = nil
        difficulty = nil
        difficultySetByHost = false
        specialRun = ""
        roomWing = ""
        hostEvent = TableEvent()
        lastTargeted = nil
        interruptGate.reset()
        continueGate.reset()
        resultsMessage = nil
        powerRefill = nil
        pops = []
        lastHeroHp = [:]
        lastMonsterHp = [:]
        pendingCatch = nil
        transportsSetByHost = false
        raidSounds.reset()
        raidSoundHost = nil
    }

    /// One open table with the code being joined: the document's host and date, and its event name and label.
    private struct TableOption { let candidate: TableChoice.Candidate; let event: TableEvent }

    /// The open tables with the code being joined, from the join observer, for `repickTable`.
    private var tableCandidates: (code: String, options: [TableOption])?
    private var lastChoiceNote: String?
    /// The current host's `rr_ctrl` as `TableChoice.pick` needs it: whether it was open at the last choice, and when it
    /// last closed (nil: never open, i.e. still joining). Reset when the host changes.
    private var ctrlTrack: (host: String, wasOpen: Bool, closedAtMs: Int64?)?

    /// Choose among `options` and act on it: the chosen table's event name and label, then `found`. Main actor only,
    /// so the observer and the watchdog never choose at the same time.
    private func applyChoice(code: String, _ options: [TableOption]) {
        guard let best = chooseHost(code: code, options.map(\.candidate)) else { return }
        // The chosen host's event name and table label follow its document (also when the watchdog switches host).
        if code == self.code, let event = options.first(where: { $0.candidate.host == best })?.event, hostEvent != event { hostEvent = event }
        found(host: best, code: code)
    }

    /// The host to join among the open tables with `code`: the current host while its `rr_ctrl` is open or closed for
    /// under `TableChoice.holdMs`, then one in presence
    /// (`TableChoice`). A `tables` document outlives its host app, so the newest one can name a host that's gone,
    /// and a connect to it fails with `Rejected(InvalidTarget)` for good.
    // SKILL-FINDING SF-019: the data-streams skill doesn't list Rejected(InvalidTarget) (no route to that peer key); check presence before trusting a table's host.
    private func chooseHost(code: String, _ candidates: [TableChoice.Candidate]) -> String? {
        let reachable = Set(ditto?.presence.graph.remotePeers.map(\.peerKey) ?? [])
        let current = code == self.code ? hostPeerKey : nil
        // CLOCK_MONOTONIC keeps counting while the device sleeps (like Android's elapsedRealtime), so a window can't
        // outlive a long suspend (rereview N3). `BotClock` (uptime) stops in sleep.
        let now = Int64(clock_gettime_nsec_np(CLOCK_MONOTONIC) / 1_000_000)
        let ctrlOpen = current.map { c in hub?.state.peers.contains { $0.peerKey == c && $0.openTopics.contains(.ctrl) } ?? false } ?? false
        // rr_ctrl decides, not presence (it lags a quit host by many seconds) and not the phase (rereview N1).
        if let current {
            var track: (host: String, wasOpen: Bool, closedAtMs: Int64?) = ctrlTrack.flatMap { $0.host == current ? $0 : nil } ?? (current, false, nil)
            if ctrlOpen { track = (current, true, nil) }
            else if track.wasOpen { track = (current, false, now) } // it just closed: the hold window starts now
            ctrlTrack = track
        } else { ctrlTrack = nil }
        let closedAt = ctrlTrack?.closedAtMs
        let best = TableChoice.pick(candidates, reachable: reachable, current: current, ctrlOpen: ctrlOpen, ctrlClosedAtMs: closedAt, nowMs: now)
        // One line per change: which host, and the other tables with this code (diagnostics for a stale table).
        let label = { (key: String) -> String in
            let short = String(key.prefix(17))
            let name = self.hub?.shortName(key) ?? short
            return name == short ? short : "\(name) [\(short)]"
        }
        let lines = candidates.sorted { $0.updatedAt > $1.updatedAt }.map { c in
            "\(c.host == best ? "→ " : "")\(label(c.host)) \(reachable.contains(c.host) ? "in presence" : "not in presence"), updated \(c.updatedAt)"
        }
        var note = "table \(code): \(candidates.count) open document(s); " + lines.joined(separator: "; ")
        if let best, best == current, !candidates.contains(where: { $0.host == best }) { note += "; → \(label(best)) kept (no document for this code)" }
        if let best, best == current, !ctrlOpen, closedAt != nil { note += " (current host: rr_ctrl closed; kept \(TableChoice.holdMs / 1000) s from the close, then while no other host is in presence)" }
        if note != lastChoiceNote { lastChoiceNote = note; AppLog.log(note) }
        return best
    }

    /// Every second: the presence-based choice again, so a phone aimed at a gone host moves when the real one shows up.
    private func repickTable() {
        guard let table = tableCandidates, table.code == code, !table.options.isEmpty else { return }
        applyChoice(code: table.code, table.options)
    }

    private func found(host: String?, code: String) {
        guard code == self.code, let host, host != hostPeerKey else { return }
        hostPeerKey = host
        phase = .connecting(host: host)
        hub?.connect(to: host)
        startAimLoop()
    }

    private func handle(_ message: HubMessage) {
        // Bot mode: the bot reads the same host messages the screen does (after the screen).
        defer {
            if let botEngine, message.peerKey == hostPeerKey || message.envelope.body.map({ if case .joinRefused = $0 { true } else { false } }) == true,
               let bytes = try? message.envelope.serializedData() {
                botEngine.onMessage(bytes, nowMs: BotClock.nowMs())
            }
        }
        switch message.envelope.body {
        case .welcome(let welcome):
            if case .connected = phase {} else { SoundPlayer.shared.cue("ui.join") } // the edge into a seat
            phase = .connected(slot: Int(welcome.slot))
            // Another host: my sounds start over. The same host again (a reconnect) keeps them: the detector's
            // late-joiner rule plays nothing stale.
            if raidSoundHost != message.peerKey { raidSounds.reset(); raidSoundHost = message.peerKey }
            continueGate.onWelcome() // a new session: the host's replayed results say whether it has our CONTINUE
        case .roomResults(let r):
            SoundPlayer.shared.raid(raidSounds.roomResults(r))
            let mine = r.heroes.first { Int($0.slot) == mySlot }?.continued ?? false
            if let row = r.heroes.first(where: { Int($0.slot) == mySlot }) { myRunStats = row.run }
            if continueGate.onResults(roomIndex: Int(r.roomIndex), lastRoom: r.lastRoom, mineContinued: mine) {
                if resultsMessage == nil {
                    // The room is over: a card in mid-drag goes back, the aim stops.
                    if aimPoint != nil { endAim() }
                    heldPowerTenths = raid?.powerTenths ?? 0
                }
                resultsMessage = (r, Date())
            }
        case .state(let state):
            // No seat (no Welcome yet, or a fan-out test host, RR_FANOUT): the State is another seat's, not ours.
            guard case .connected(let slot) = phase else { return }
            SoundPlayer.shared.raid(raidSounds.state(state, mySlot: slot, nowMs: raidSoundClock()))
            var view = PlayerRaidView()
            view.monsters = state.monsters.enumerated().map { i, m in
                PlayerMonster(index: i, wireID: m.id, hpPercent: Int(m.hpPct), glow: RaidElement(proto: m.glow),
                              frozen: m.frozen, poisoned: m.poisoned, marked: m.marked,
                              ability: m.ability, abilityMs: Int(m.abilityMs), abilityWindupMs: Int(m.abilityWindupMs),
                              abilityTarget: m.abilityTarget > 0 ? Int(m.abilityTarget) - 1 : nil, boss: m.boss)
            }
            view.heroes = state.heroes.map { h in
                PlayerHero(slot: Int(h.slot), classID: RaidClass.id(for: h.heroClass) ?? "warrior", portraitID: Int(h.portraitID),
                           hp: Int(h.hp), maxHp: Int(h.maxHp), downMs: Int(h.downMs), shielded: h.shielded,
                           guarded: h.guarded, taunting: h.taunting, name: h.name,
                           life: RaidHeroLife(proto: h.life), reviveWindowMs: Int(h.reviveWindowMs), away: h.away,
                           shieldMs: Int(h.shieldMs), hitBy: h.hitBy > 0 ? Int(h.hitBy) - 1 : nil,
                           vote: RaidDifficulty(proto: h.vote), bot: h.bot)
            }
            view.loot = state.loot.filter { !$0.claimed }.map { (Int($0.lootID), $0.itemID) }
            view.treasure = state.loot.map {
                TreasurePotion(lootID: Int($0.lootID), itemID: $0.itemID, claimed: $0.claimed,
                               takenBySlot: $0.claimedBy > 0 ? Int($0.claimedBy) - 1 : nil)
            }
            view.score = Int(state.score)
            view.powerTenths = Int(state.yourPowerTenths)
            view.hand = state.hand
            view.belt = state.belt
            view.roomMsLeft = Int(state.roomMsLeft)
            view.enraged = state.enraged
            view.interruptReady = state.interruptReady
            popChanges(view)
            // Between rooms every State carries the power the host holds (after the finisher's cost), for the "+N".
            if continueGate.betweenRooms { heldPowerTenths = view.powerTenths }
            interruptGate.onState(interruptReady: state.interruptReady, nowMs: BotClock.nowMs())
            // The warning's "Uncountered" figure belongs to one telegraph: bind it to the ability on the first
            // State that shows it (Targeted may arrive first), and drop it once that telegraph ends.
            if var alert = lastTargeted {
                let m = view.monsters.indices.contains(alert.monsterIndex) ? view.monsters[alert.monsterIndex] : nil
                if alert.ability == 0 {
                    if let m, m.telegraphing { alert.ability = m.ability; lastTargeted = alert }
                } else if !(m?.telegraphing == true && m?.ability == alert.ability) {
                    lastTargeted = nil
                }
            }
            raid = view
        case .hurt(let hurt):
            SoundPlayer.shared.raid(raidSounds.hurt(hurt, mySlot: mySlot ?? -1))
            let guarded = hurt.guardSlot > 0
            // The host also sends a Hurt to the guard (Guard Ally): then it's the teammate's hit, taken for them.
            let iGuarded = guarded && Int(hurt.guardSlot) - 1 == mySlot
            let ability = hurt.ability == 0 ? nil : catalog?.abilities[hurt.ability]?.name.uppercased()
            let text: String
            if hurt.dodged { text = ability.map { "Dodged \($0)!" } ?? "Dodged!" }
            else if hurt.blocked { text = ability.map { "Blocked \($0)!" } ?? "Blocked!" }
            else if iGuarded { text = "You took \(ability ?? "a hit") for a teammate: -\(NumberText.grouped(hurt.damage))" }
            else if guarded { text = "\(playerName(slot: Int(hurt.guardSlot) - 1)) took \(ability ?? "the hit") for you" }
            else if let ability { text = hurt.knockedDown ? "\(ability) knocked you down!" : "\(ability)! -\(NumberText.grouped(hurt.damage))" }
            else { text = hurt.knockedDown ? "Knocked down!" : "Hit! -\(NumberText.grouped(hurt.damage))" }
            lastHurt = HurtFeedback(id: nextHurtID, text: text, damage: Int(hurt.damage),
                                    protected: hurt.dodged || hurt.blocked || (guarded && !iGuarded),
                                    knockedDown: hurt.knockedDown, seq: feedbackSeq())
            nextHurtID += 1
            // An ability that landed on you buzzes harder (not one a guard took for you, nor one you took as the guard).
            let abilityHitMe = ability != nil && !guarded && !hurt.dodged && !hurt.blocked
            Haptics.hit(heavy: hurt.knockedDown || abilityHitMe)
        case .targeted(let targeted):
            SoundPlayer.shared.raid(raidSounds.targeted())
            // A telegraph on you (a slam: everyone): buzz now; the warning and its countdown follow the State.
            lastTargeted = TargetedAlert(id: nextHurtID, monsterIndex: Int(targeted.monsterIndex), damage: Int(targeted.damage))
            nextHurtID += 1
            Haptics.warn()
        case .catchPrompt(let prompt):
            pendingCatch = PendingCatch(id: prompt.catchID, fromSlot: Int(prompt.fromSlot), windowMs: Int(prompt.windowMs), receivedAt: Date())
            Haptics.hit(heavy: false)
        case .healed(let healed):
            SoundPlayer.shared.raid(raidSounds.healed(healed, mySlot: mySlot ?? -1))
            let quality: HealLine.Quality = switch healed.quality {
            case .perfect: .perfect
            case .missed: .missed
            case .caught: .caught
            default: .none
            }
            // A heal that restored nothing (a party heal on a full-HP hero) has no line: never "Healed +0".
            if let text = HealLine.text(amount: Int(healed.amount), onYou: Int(healed.toSlot) == mySlot,
                                        targetName: playerName(slot: Int(healed.toSlot)), quality: quality) {
                lastResult = CastFeedback(id: UInt32.max - UInt32(nextHurtID), text: text, good: true, combo: false, seq: feedbackSeq())
                nextHurtID += 1
            }
        case .itemAwarded(let award):
            let mine = award.playerID == playerID
            SoundPlayer.shared.raid(raidSounds.itemAwarded(mine: mine))
            let name = catalog?.lootNames[award.itemType] ?? "the potion"
            lastResult = CastFeedback(id: UInt32.max - UInt32(nextHurtID), text: mine ? "You got \(name)! +50" : "Someone else grabbed \(name)",
                                      good: mine, combo: false, seq: feedbackSeq())
            nextHurtID += 1
        case .castResult(let result):
            interruptGate.onCastResult(castID: result.castID, ok: result.outcome == .ok)
            let pending = pendingCasts.removeValue(forKey: result.castID)
            let card = pending?.card
            // My card's element; an interrupt, a potion or a cast this phone didn't send: no moment (the screen's cue).
            let element = pending?.interrupt == true ? nil : card.map { RaidHostSound.element($0.element?.rawValue ?? "none") }
            SoundPlayer.shared.raid(raidSounds.castResult(result, cardElement: element, nowMs: raidSoundClock()))
            let itemName = pending?.item.flatMap { catalog?.lootNames[$0] }
            if let pending {
                popCast(pending, ok: result.outcome == .ok, noPower: result.outcome == .noPower,
                        damage: Int(result.damage), weakness: result.weakness)
            }
            let name = card?.name ?? itemName ?? (pending?.interrupt == true ? "Interrupt" : "Cast")
            let text: String
            if pending?.interrupt == true {
                text = switch result.outcome {
                case .ok: "INTERRUPTED! The ability is cancelled"
                case .noTarget: "Interrupt: nothing to stop"
                case .knockedDown: "You're knocked down"
                default: "Interrupt already used this run"
                }
            } else {
            switch result.outcome {
            case .ok:
                let combos = result.combos.compactMap { RaidCombo(proto: $0)?.title }.joined(separator: " ")
                if card?.isAttack == false {
                    text = "\(name)!"
                } else {
                    text = "\(name) \(NumberText.grouped(result.damage))" + (result.weakness ? " · WEAKNESS ×3" : "") + (combos.isEmpty ? "" : " · \(combos)")
                        + (result.kills > 1 ? " · \(result.kills) KILLS" : (result.kill ? " · KILL" : ""))
                }
            case .noPower: text = "\(name): not enough power"
            case .knockedDown: text = "You're knocked down"
            case .noTarget:
                text = card?.name == "Revive" ? "\(name): nobody is knocked down"
                    : (card?.needsTeammate == true ? "\(name): pick a teammate" : "\(name): no target")
            default: text = "\(name): can't play that now"
            }
            }
            lastResult = CastFeedback(id: result.castID, text: text, good: result.outcome == .ok, combo: result.combo, seq: feedbackSeq())
        case .phase(let phase):
            SoundPlayer.shared.raid(raidSounds.phase(phase)) // LOBBY resets the detector
            difficulty = RaidDifficulty(proto: phase.difficulty)
            difficultySetByHost = phase.difficultySetByHost
            specialRun = phase.specialRun
            roomWing = RoomBackdrop.wing(current: roomWing, incoming: RaidSnapshot.wingID(phase.wing))
            if phase.roomCount > 0 { roomCount = Int(phase.roomCount) }
            switch phase.phase {
            case .lobby:
                runNoted = false
                lastRunClaim = nil
                myRunStats = nil
                if helloStale { helloStale = false; updateHello(resend: true) }
                // Back in the lobby for a new raid: the battle screen goes, the lobby shows.
                raid = nil
                roomIndex = nil
                results = nil
                lastResult = nil
                lastHurt = nil
                lastTargeted = nil
                interruptGate.reset()
                pops = []
                lastHeroHp = [:]
                lastMonsterHp = [:]
                continueGate.reset()
                resultsMessage = nil
                powerRefill = nil
            case .results:
                noteRunFinished(phase)
                // VICTORY: the boss fell. ENDED: the host stopped the raid. Anything else is a defeat.
                results = RaidResults(defeat: phase.outcome != .ended && phase.outcome != .victory, roomsCleared: Int(phase.roomsCleared),
                                      score: Int(phase.score), victory: phase.outcome == .victory, roomCount: roomCount)
                pendingCatch = nil
                // VICTORY keeps the boss room's results (the run's totals); a defeat or End raid has none.
                if phase.outcome != .victory { resultsMessage = nil; continueGate.reset() }
            default:
                noteRunStarted(runID: phase.runID)
                results = nil
                // A new room starts with an empty feedback line (no hit or cast carried over from the last room).
                if !FeedbackLine.keepAcross(previousRoom: roomIndex, room: Int(phase.roomIndex)) { lastHurt = nil; lastResult = nil }
                roomIndex = Int(phase.roomIndex)
                roomKind = RaidRoomKind(proto: phase.roomKind)
                let wasBetween = continueGate.betweenRooms
                continueGate.onRoomStarted(Int(phase.roomIndex))
                if !continueGate.open, resultsMessage != nil {
                    resultsMessage = nil
                    // The next room: everyone gets `betweenRoomPower` on top of the power held at the clear.
                    if wasBetween, let catalog {
                        let amount = PowerRefill.amount(heldTenths: heldPowerTenths, maxPower: catalog.powerMax,
                                                        betweenRoomPower: catalog.betweenRoomPower)
                        if amount > 0 { powerRefill = (amount, Date()) }
                    }
                }
            }
        case .joinRefused(let refused):
            if let host = hostPeerKey { refusedBy[host] = BotClock.nowMs() }
            // Only a tournament holds bot mode off that host for a minute; a launch pause (STARTING) opens in seconds.
            if refused.reason == .tournament, let host = hostPeerKey { tournamentRefusedBy[host] = BotClock.nowMs() }
            if bot?.joinCode != nil {
                // A join code: the tables it can join are that code's (the list goes with `leave()`).
                botHosts = TableChoice.codeBotHosts(tableCandidates?.options.map(\.candidate) ?? [],
                                                    reachable: Set(ditto?.presence.graph.remotePeers.map(\.peerKey) ?? []),
                                                    refusedBy: hostPeerKey)
            }
            let reason = switch refused.reason {
            case .tableFull: "This table is full."
            case .tournament: "This table is running a PvP tournament. The Raid is paused until it ends."
            case .starting: "This table is starting up. Try again in a moment."
            default: "This raid has already started. Wait for the next one."
            }
            leave()
            error = reason
        case .setTransports(let set):
            guard message.peerKey == hostPeerKey, let mode = TransportMode(proto: set.mode) else { return }
            transportsSetByHost = mode != .all
            hostLostSince = nil
            Task { await bootstrap?.setTransports(mode) }
        default:
            break
        }
    }

    // MARK: Pops

    private func pop(_ target: Pop.Target, _ text: String, _ kind: Pop.Kind, source: Int? = nil) {
        let now = Date()
        pops.removeAll { now.timeIntervalSince($0.at) > 2 }
        pops.append(Pop(id: nextPopID, target: target, text: text, kind: kind, at: now, source: source))
        nextPopID += 1
    }

    /// Every hero's HP change (anyone's heal, a monster's hit) pops on their card; a monster losing
    /// HP flashes (your own hits also get a number, from CastResult).
    private func popChanges(_ view: PlayerRaidView) {
        for h in view.heroes {
            guard let last = lastHeroHp[h.slot], last.maxHp == h.maxHp, last.hp != h.hp else { continue }
            if h.hp > last.hp { pop(.hero(slot: h.slot), "+\(NumberText.grouped(h.hp - last.hp))", .heal) }
            else { pop(.hero(slot: h.slot), "-\(NumberText.grouped(last.hp - h.hp))", .damage, source: h.hitBy) }
        }
        lastHeroHp = Dictionary(uniqueKeysWithValues: view.heroes.map { ($0.slot, (hp: $0.hp, maxHp: $0.maxHp)) })
        for m in view.monsters where (lastMonsterHp[m.index] ?? 0) > m.hpPercent {
            pop(.monster(index: m.index), "", .flash)
        }
        lastMonsterHp = Dictionary(uniqueKeysWithValues: view.monsters.map { ($0.index, $0.hpPercent) })
    }

    /// Your cast, on its target: the damage on the monster (an area attack's total on the first one it
    /// hit), a support card's name on the teammate, or why it failed.
    private func popCast(_ pending: PendingCast, ok: Bool, noPower: Bool, damage: Int, weakness: Bool) {
        let firstAlive = raid?.monsters.first(where: \.alive)?.index ?? 0
        if pending.interrupt {
            pop(.monster(index: pending.monster ?? firstAlive), ok ? "INTERRUPTED" : "CAN'T", .info)
            return
        }
        guard let card = pending.card else {
            // A belt potion: its name on the hero; the "+N" follows from the HP change.
            let name = pending.item.flatMap { catalog?.lootNames[$0] }?.uppercased() ?? "POTION"
            pop(.hero(slot: pending.heroSlot ?? mySlot ?? 0), ok ? name : "CAN'T", .info)
            return
        }
        let target: Pop.Target = card.isAttack ? .monster(index: pending.monster ?? firstAlive)
            : .hero(slot: pending.heroSlot ?? mySlot ?? 0)
        if ok && card.isAttack {
            let text = "-\(NumberText.grouped(damage))" + (card.targetsAll ? " ALL" : "") + (weakness ? " ×3" : "")
            pop(card.targetsAll ? .monster(index: firstAlive) : target, text, .damage)
        } else if ok {
            pop(target, card.name.uppercased(), .info)
        } else {
            pop(target, noPower ? "NO POWER" : "CAN'T", .info)
        }
    }

    // MARK: Aim

    /// Call while the finger is down; x and y in 0...1. `card` = the card being dragged.
    public func aim(x: Double, y: Double, card: UInt32 = 1) {
        aimCard = card
        aimPoint = (Float(min(max(x, 0), 1)), Float(min(max(y, 0), 1)))
    }

    public func endAim() {
        aimPoint = nil
        stopsToSend = 3 // rr_live is unreliable: repeat the "stopped" frame
    }

    private func startAimLoop() {
        guard aimLoop == nil else { return }
        aimLoop = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 66_000_000) // ~15 Hz
                self?.sendAimTick()
            }
        }
    }

    /// Debug: RR_AUTOAIM=1 moves the dot in a circle, for latency runs without a finger on the screen.
    private let autoAim = ProcessInfo.processInfo.environment["RR_AUTOAIM"] == "1"
    private var autoAimAngle = 0.0

    private func sendAimTick() {
        guard let hub, let host = hostPeerKey else { return }
        if autoAim {
            autoAimAngle += 0.12
            aim(x: 0.5 + 0.3 * cos(autoAimAngle), y: 0.5 + 0.3 * sin(autoAimAngle))
        }
        var envelope = RREnvelope()
        if let point = aimPoint {
            envelope.aim.cardID = aimCard
            envelope.aim.x = point.x
            envelope.aim.y = point.y
        } else if stopsToSend > 0 {
            stopsToSend -= 1
            envelope.aim.cardID = 0
        } else {
            return
        }
        hub.send(envelope, to: host, on: .live)
    }
}

/// Short buzzes for hits and catches (iPhone only).
enum Haptics {
    @MainActor
    static func hit(heavy: Bool) {
        #if os(iOS)
        UIImpactFeedbackGenerator(style: heavy ? .heavy : .medium).impactOccurred()
        #endif
    }

    /// A telegraph warning: a warning-pattern buzz.
    @MainActor
    static func warn() {
        #if os(iOS)
        UINotificationFeedbackGenerator().notificationOccurred(.warning)
        #endif
    }
}
