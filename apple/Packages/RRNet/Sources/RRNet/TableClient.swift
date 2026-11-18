@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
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
    public var alive: Bool { hpPercent > 0 }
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
    public var down: Bool { downMs > 0 }
    public var hpFraction: Double { maxHp == 0 ? 0 : Double(hp) / Double(maxHp) }
}

/// What the phone shows of the room, from the host's State (10 Hz, rr_live).
public struct PlayerRaidView: Sendable, Equatable {
    public var monsters: [PlayerMonster] = []
    public var heroes: [PlayerHero] = []
    public var loot: [(lootID: Int, itemID: UInt32)] = []
    public var score = 0
    public var powerTenths = 0
    public var hand: [UInt32] = []
    public var receivedAt = Date()

    /// The first living monster (what a card with no target hits).
    public var monster: PlayerMonster? { monsters.first { $0.alive } ?? monsters.first }
    public var monsterWireID: UInt32? { monster?.wireID }
    public var monsterHpPercent: Int { monster?.hpPercent ?? 0 }
    public var glow: RaidElement? { monster?.glow }
    public var frozen: Bool { monster?.frozen ?? false }
    public var cleared: Bool { !monsters.isEmpty && monsters.allSatisfy { !$0.alive } }

    public static func == (a: PlayerRaidView, b: PlayerRaidView) -> Bool {
        a.monsters == b.monsters && a.heroes == b.heroes && a.loot.map(\.lootID) == b.loot.map(\.lootID)
            && a.score == b.score && a.powerTenths == b.powerTenths && a.hand == b.hand && a.receivedAt == b.receivedAt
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
}

/// Feedback for the last cast (CastResult).
public struct CastFeedback: Sendable, Equatable, Identifiable {
    public let id: UInt32
    public let text: String
    public let good: Bool
    public let combo: Bool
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
    private let playerID: Data
    /// This install's player id (Hello / ArenaHello player_id).
    public var playerIDData: Data { playerID }
    private let helloBox = HelloBox()

    /// Raid choices, picked before joining (remembered).
    public var classID: String { didSet { UserDefaults.standard.set(classID, forKey: "classID"); updateHello(resend: true) } }
    public var portraitID: Int { didSet { UserDefaults.standard.set(portraitID, forKey: "portraitID"); updateHello(resend: true) } }
    public private(set) var catalog: RaidCatalog?
    public private(set) var raid: PlayerRaidView?
    public private(set) var lastResult: CastFeedback?
    public private(set) var roomIndex: Int?
    public private(set) var roomKind: RaidRoomKind = .normal
    public private(set) var pendingCatch: PendingCatch?
    public private(set) var lastHurt: HurtFeedback?
    private var nextHurtID = 1
    /// This phone's seat, from Welcome.
    public var mySlot: Int? { if case .connected(let s) = phase { return s } else { return nil } }
    public var me: PlayerHero? { raid?.heroes.first { $0.slot == mySlot } }
    public var teammates: [PlayerHero] { raid?.heroes.filter { $0.slot != mySlot } ?? [] }
    /// Starts at a random value so a restarted app never reuses a recent cast id (the host dedupes by id).
    private var nextCastID = UInt32.random(in: 1...0x3FFF_FFFF)
    private var pendingCasts: [UInt32: RaidCard] = [:]
    private var aimCard: UInt32 = 1
    /// Debug: RR_AUTOPLAY=1 plays by itself (Mage freezes, Warrior shatters), for test runs.
    private let autoPlay = ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1"
    private var lastAutoCast = Date.distantPast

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
        guard let ditto = bootstrap.ditto, self.ditto == nil else { return }
        self.ditto = ditto
        self.bootstrap = bootstrap
        self.catalog = catalog
        let hub = StreamHub(ditto: ditto, role: .player)
        updateHello(resend: false)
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
        if code.count == 4 { join() }
        watchdog = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 1_000_000_000)
                await self?.checkHostReachable()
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
        helloBox.set(hello)
        // Changing class or portrait at the table: say Hello again so the host reseats us.
        if resend, let hub, let host = hostPeerKey {
            hub.send(hello, to: host, on: .ctrl)
        }
    }

    // MARK: Casting

    /// Cast a card (Cast on rr_ctrl; the host answers with CastResult). Attacks go at
    /// `monster` (nil = the first living one); teammate cards at `heroSlot` (nil = yourself).
    public func cast(_ card: RaidCard, monster: Int? = nil, heroSlot: Int? = nil) {
        guard let hub, let host = hostPeerKey else { return }
        let castID = nextCastID
        nextCastID &+= 1
        var envelope = RREnvelope()
        envelope.cast.castID = castID
        envelope.cast.cardID = card.wireID
        if card.isAttack {
            if let monster { envelope.cast.target.monsterIndex = UInt32(monster) }
        } else if let heroSlot {
            envelope.cast.target.heroSlot = UInt32(heroSlot)
        }
        if hub.send(envelope, to: host, on: .ctrl) { pendingCasts[castID] = card }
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

    /// Tap a potion in a Treasure room; the host gives it to the first tap it receives.
    public func claimLoot(_ lootID: Int) {
        guard let hub, let host = hostPeerKey else { return }
        var envelope = RREnvelope()
        envelope.itemClaim.itemID = UInt32(lootID)
        envelope.itemClaim.tapTimeMs = Int64(Date().timeIntervalSince1970 * 1000)
        hub.send(envelope, to: host, on: .ctrl)
    }

    /// Power right now: last State plus the refill since (the host's number wins on the next State).
    public func predictedPower(at date: Date = Date()) -> Double {
        guard let raid, let catalog else { return 0 }
        let elapsed = max(0, date.timeIntervalSince(raid.receivedAt))
        return min(Double(catalog.powerMax), Double(raid.powerTenths) / 10 + elapsed * Double(catalog.refillPerSecond))
    }

    private func autoPlayTick() {
        guard autoPlay, let raid, let catalog, !raid.monsters.isEmpty else { return }
        if pendingCatch != nil {
            answerCatch(success: true, accuracy: Double.random(in: 0.5...1))
            return
        }
        if let loot = raid.loot.first, Bool.random() { claimLoot(loot.lootID) }
        guard let me, !me.down, !raid.cleared else { return }
        let power = predictedPower()
        let hand = raid.hand.compactMap { catalog.card($0) }.filter { Double($0.cost) <= power }
        guard !hand.isEmpty else { return }
        let sinceLast = Date().timeIntervalSince(lastAutoCast)
        guard sinceLast > 0.8 else { return }
        let target = raid.monsters.filter(\.alive).randomElement()?.index
        let hurt = teammates.filter { !$0.down }.min { $0.hpFraction < $1.hpFraction }
        var pick: (RaidCard, Int?, Int?)?
        if let down = teammates.first(where: \.down), let revive = hand.first(where: { $0.name == "Revive" }) {
            pick = (revive, nil, down.slot)
        } else if let hurt, hurt.hpFraction < 0.6, let heal = hand.first(where: { $0.needsTeammate && $0.summary.contains("heal") }) {
            pick = (heal, nil, hurt.slot)
        } else if raid.frozen, let shatter = hand.filter({ $0.element == .physical && $0.isAttack }).max(by: { $0.damage < $1.damage }) {
            pick = (shatter, raid.monster?.index, nil) // Shatter now
        } else if let weak = hand.first(where: { card in card.isAttack && card.element != nil && raid.monsters.contains { $0.alive && $0.glow == card.element } }) {
            pick = (weak, raid.monsters.first { $0.alive && $0.glow == weak.element }?.index, nil)
        } else if me.hpFraction < 0.5, let guardCard = hand.first(where: { $0.target == .self || $0.target == .allyOrSelf }) {
            pick = (guardCard, nil, nil)
        } else if let ally = hand.first(where: { $0.needsTeammate && !$0.summary.contains("revive") }), let mate = teammates.first(where: { !$0.down }), sinceLast > 3 {
            pick = (ally, nil, mate.slot)
        } else if sinceLast > 2.5, let any = hand.filter(\.isAttack).min(by: { $0.cost < $1.cost }) {
            pick = (any, target, nil)
        }
        if let (card, monster, slot) = pick {
            lastAutoCast = Date()
            cast(card, monster: monster, heroSlot: slot)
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
            print("[RuneRaid] host unreachable for \(Int(Self.revertAfter)) s after a table switch; transports back to this phone's own setting")
            transportsSetByHost = false
            hostLostSince = nil
            await bootstrap.setTransports(TransportSet.saved) // back to the player's own choice
        }
    }

    public func join() {
        guard let ditto, code.count == 4 else { return }
        UserDefaults.standard.set(code, forKey: "lastJoinCode")
        observer?.cancel()
        phase = .lookingUp(code: code)
        let code = self.code
        do {
            observer = try ditto.store.registerObserver(
                query: "SELECT * FROM tables WHERE _id.eventId = :eventId AND joinCode = :code AND status = 'open'",
                arguments: ["eventId": TableHost.eventID, "code": code]
            ) { @Sendable [weak self] result in
                // Newest host wins if two tables ever share a code.
                let best = result.items
                    .map { ((($0.value["updatedAt"] ?? nil) as? String) ?? "", (($0.value["hostPeerKey"] ?? nil) as? String) ?? "") }
                    .filter { !$0.1.isEmpty }
                    .max { $0.0 < $1.0 }?.1
                Task { @MainActor [weak self] in self?.found(host: best, code: code) }
            }
        } catch {
            self.error = "Lookup failed: \(error.localizedDescription)"
        }
    }

    public func leave() {
        observer?.cancel()
        observer = nil
        hub?.disconnect()
        hostPeerKey = nil
        phase = .idle
        // A fresh start for the next table.
        raid = nil
        roomIndex = nil
        lastResult = nil
        lastHurt = nil
        pendingCatch = nil
        transportsSetByHost = false
    }

    private func found(host: String?, code: String) {
        guard code == self.code, let host, host != hostPeerKey else { return }
        hostPeerKey = host
        phase = .connecting(host: host)
        hub?.connect(to: host)
        startAimLoop()
    }

    private func handle(_ message: HubMessage) {
        switch message.envelope.body {
        case .welcome(let welcome):
            phase = .connected(slot: Int(welcome.slot))
        case .state(let state):
            var view = PlayerRaidView()
            view.monsters = state.monsters.enumerated().map { i, m in
                PlayerMonster(index: i, wireID: m.id, hpPercent: Int(m.hpPct), glow: RaidElement(proto: m.glow),
                              frozen: m.frozen, poisoned: m.poisoned, marked: m.marked)
            }
            view.heroes = state.heroes.map { h in
                PlayerHero(slot: Int(h.slot), classID: RaidClass.id(for: h.heroClass) ?? "warrior", portraitID: Int(h.portraitID),
                           hp: Int(h.hp), maxHp: Int(h.maxHp), downMs: Int(h.downMs), shielded: h.shielded,
                           guarded: h.guarded, taunting: h.taunting, name: h.name)
            }
            view.loot = state.loot.filter { !$0.claimed }.map { (Int($0.lootID), $0.itemID) }
            view.score = Int(state.score)
            view.powerTenths = Int(state.yourPowerTenths)
            view.hand = state.hand
            raid = view
            autoPlayTick()
        case .hurt(let hurt):
            let guarded = hurt.guardSlot > 0
            let text: String
            if hurt.dodged { text = "Dodged!" }
            else if hurt.blocked { text = "Blocked!" }
            else if guarded && Int(hurt.guardSlot) - 1 == mySlot { text = "You took a hit for a teammate: -\(hurt.damage)" }
            else if guarded { text = "P\(hurt.guardSlot) took the hit for you" }
            else { text = hurt.knockedDown ? "Knocked down!" : "Hit! -\(hurt.damage)" }
            lastHurt = HurtFeedback(id: nextHurtID, text: text, damage: Int(hurt.damage),
                                    protected: hurt.dodged || hurt.blocked || (guarded && Int(hurt.guardSlot) - 1 != mySlot),
                                    knockedDown: hurt.knockedDown)
            nextHurtID += 1
            Haptics.hit(heavy: hurt.knockedDown)
        case .catchPrompt(let prompt):
            pendingCatch = PendingCatch(id: prompt.catchID, fromSlot: Int(prompt.fromSlot), windowMs: Int(prompt.windowMs), receivedAt: Date())
            Haptics.hit(heavy: false)
        case .healed(let healed):
            let quality = switch healed.quality {
            case .perfect: " · PERFECT"
            case .missed: " · missed"
            default: ""
            }
            let text = Int(healed.toSlot) == mySlot ? "Healed +\(healed.amount)\(quality)" : "Your heal on P\(healed.toSlot + 1): +\(healed.amount)\(quality)"
            lastResult = CastFeedback(id: UInt32.max - UInt32(nextHurtID), text: text, good: true, combo: false)
            nextHurtID += 1
        case .itemAwarded(let award):
            let mine = award.playerID == playerID
            let name = catalog?.lootNames[award.itemType] ?? "the potion"
            lastResult = CastFeedback(id: UInt32.max - UInt32(nextHurtID), text: mine ? "You got \(name)! +50" : "Someone else grabbed \(name)",
                                      good: mine, combo: false)
            nextHurtID += 1
        case .castResult(let result):
            let card = pendingCasts.removeValue(forKey: result.castID)
            let name = card?.name ?? "Cast"
            let text: String
            switch result.outcome {
            case .ok:
                let combos = result.combos.compactMap { RaidCombo(proto: $0)?.title }.joined(separator: " ")
                if card?.isAttack == false {
                    text = "\(name)!"
                } else {
                    text = "\(name) \(result.damage)" + (result.weakness ? " · WEAKNESS ×3" : "") + (combos.isEmpty ? "" : " · \(combos)")
                        + (result.kills > 1 ? " · \(result.kills) KILLS" : (result.kill ? " · KILL" : ""))
                }
            case .noPower: text = "\(name): not enough power"
            case .knockedDown: text = "You're knocked down"
            case .noTarget:
                text = card?.name == "Revive" ? "\(name): nobody is knocked down"
                    : (card?.needsTeammate == true ? "\(name): pick a teammate" : "\(name): no target")
            default: text = "\(name): can't play that now"
            }
            lastResult = CastFeedback(id: result.castID, text: text, good: result.outcome == .ok, combo: result.combo)
        case .phase(let phase):
            roomIndex = Int(phase.roomIndex)
            roomKind = RaidRoomKind(proto: phase.roomKind)
        case .setTransports(let set):
            guard message.peerKey == hostPeerKey, let mode = TransportMode(proto: set.mode) else { return }
            transportsSetByHost = mode != .all
            hostLostSince = nil
            Task { await bootstrap?.setTransports(mode) }
        default:
            break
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
}
