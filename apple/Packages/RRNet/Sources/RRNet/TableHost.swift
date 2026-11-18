@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRProto

/// A seated player as the host screen shows them.
public struct TablePlayer: Identifiable, Sendable, Equatable {
    public var id: Int { slot }
    public let slot: Int
    public var peerKey: String
    public var playerID: String      // hex of Hello.player_id; the rules key
    public var deviceName: String
    public var classID: String
    public var portraitID: Int
    /// Aim reticle (0…1), shown while the player drags a card.
    public var x: Double = 0.5
    public var y: Double = 0.5
    public var aiming = false
    public var aimCard: UInt32 = 0
    public var connected = true
}

/// Something the host scene should animate.
public struct SceneEvent: Identifiable, Sendable {
    public enum Kind: Sendable {
        /// A player's card landed (damage numbers, combo banners) or a support card was played.
        case cast(slot: Int, cardName: String, outcome: RaidCastOutcome, targetSlot: Int?)
        case attack(monsterIndex: Int, slot: Int, damage: Int, blocked: Bool, dodged: Bool, guardSlot: Int?, knockedDown: Bool)
        case poison(monsterIndex: Int, damage: Int)
        case splash(damage: Int)
        case healed(slot: Int, amount: Int, quality: RaidCatchQuality?)
        case up(slot: Int)
        case loot(slot: Int, name: String)
        case cleared(clean: Bool, points: Int)
    }
    public let id: Int
    public let kind: Kind
}

/// Host side of a Raid table: join code and `tables` document, seats, the room's rules, and
/// the stream traffic: Hello → Welcome, Cast → CastResult (rr_ctrl), State at 10 Hz (rr_live).
///
/// `tables` document (docs/02-technical-architecture.md, written per the Ditto data-modeling
/// skill): composite `_id` {eventId, tableNo} so permissions can scope by event; one writer
/// (this host), so every field is a plain register. Players subscribe to the event and find
/// the host by `joinCode`.
@MainActor
@Observable
public final class TableHost {
    public static let eventID = "dev"

    public let tableNo: Int
    public private(set) var joinCode: String
    public private(set) var players: [Int: TablePlayer] = [:]
    public private(set) var hub: StreamHub?
    public private(set) var error: String?
    public private(set) var tablePublished = false
    /// Latest view of the room (10 Hz).
    public private(set) var snapshot: RaidSnapshot?
    public private(set) var events: [SceneEvent] = []
    public var comboCount: Int { snapshot?.combos ?? 0 }
    /// Set when the presenter switches the whole table's transports; nil = never switched.
    public private(set) var tableTransports: TransportMode?

    public let rules: RaidRules
    public var catalog: RaidCatalog { rules.catalog }
    public var autoStart = ProcessInfo.processInfo.environment["RR_AUTOSTART"] == "1"

    private var slotsByPlayer: [String: Int] = [:]
    private var recentCasts: [String: [UInt32]] = [:]
    /// Lobby: when each player's streams were last seen missing (seat freed after 5 s).
    private var lostSince: [String: Date] = [:]  // per player, last 64 cast ids (dedupe)
    private var nextEventID = 1
    private var tick: UInt32 = 0
    private let startUptime = DispatchTime.now().uptimeNanoseconds
    private var loop: Task<Void, Never>?
    private var consumer: Task<Void, Never>?
    private var arenaSubscription: DittoSyncSubscription?

    public init(rules: RaidRules) {
        self.rules = rules
        let defaults = UserDefaults.standard
        var no = defaults.integer(forKey: "tableNo")
        if no == 0 { no = Int.random(in: 1...9999); defaults.set(no, forKey: "tableNo") }
        tableNo = no
        // RR_HOST_CODE (test runs) fixes the join code so players can be launched with RR_JOIN_CODE.
        joinCode = ProcessInfo.processInfo.environment["RR_HOST_CODE"].map { String($0.uppercased().prefix(4)) } ?? Self.makeJoinCode()
    }

    /// Letters that can't be misread for each other or for digits.
    static func makeJoinCode() -> String {
        let alphabet = Array("ACDEFHJKMNPRTUVWXY")
        return String((0..<4).map { _ in alphabet.randomElement()! })
    }

    var nowMs: Int64 { Int64((DispatchTime.now().uptimeNanoseconds - startUptime) / 1_000_000) }

    public func start(ditto: Ditto?) async {
        guard let ditto, hub == nil else { return }
        self.ditto = ditto
        let hub = StreamHub(ditto: ditto, role: .host)
        self.hub = hub
        do {
            try hub.bind()
        } catch {
            self.error = "Bind failed: \(error.localizedDescription)"
            return
        }
        consumer = Task { [weak self] in
            for await message in hub.messages { self?.handle(message) }
        }
        await publishTable(ditto: ditto)
        // Hosts hold the event's Arena matches too (docs/02, "Subscriptions"), so a host between two
        // phones can relay the lobby document: a peer only forwards documents it holds itself
        // (sync-subscriptions skill, "Trace every hop").
        arenaSubscription = try? ditto.sync.registerSubscription(
            query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
            arguments: ["eventId": Self.eventID]
        )
        // Game loop at 20 Hz; State goes out every other tick (10 Hz).
        loop = Task { [weak self] in
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 50_000_000)
                n += 1
                self?.step(sendState: n % 2 == 0)
            }
        }
    }

    // MARK: Room

    public var canStart: Bool { !rules.started && !players.isEmpty }

    public func startRoom() {
        guard !rules.started else { return }
        rules.startRoom(nowMs: nowMs)
        broadcastPhase()
        AppLog.log("room \(rules.snapshot(nowMs: nowMs).roomIndex + 1) started with \(players.count) player(s)")
    }

    private func step(sendState: Bool) {
        let now = nowMs
        let newRoom = rules.tick(nowMs: now)
        handleRuleEvents()
        if newRoom { broadcastPhase() }
        guard sendState else { return }
        let view = rules.snapshot(nowMs: now)
        snapshot = view
        refreshConnected()
        sendStates(view)
    }

    private func broadcastPhase() {
        var envelope = RREnvelope()
        envelope.phase.phase = .room
        envelope.phase.roomIndex = UInt32(rules.snapshot(nowMs: nowMs).roomIndex)
        envelope.phase.wing = .fungalCavern
        envelope.phase.roomKind = rules.snapshot(nowMs: nowMs).kind.proto
        hub?.broadcast(envelope, on: .ctrl)
    }

    private func addScene(_ kind: SceneEvent.Kind) {
        events.append(SceneEvent(id: nextEventID, kind: kind))
        nextEventID += 1
        if events.count > 40 { events.removeFirst(events.count - 40) }
    }

    private func slot(of playerID: String?) -> Int? {
        guard let playerID else { return nil }
        return players.values.first { $0.playerID == playerID }?.slot
    }

    private func peer(of playerID: String) -> String? {
        players.values.first { $0.playerID == playerID && $0.connected }?.peerKey
    }

    /// Rules events → messages to the phones involved, and animations on this screen.
    private func handleRuleEvents() {
        guard let hub else { return }
        for event in rules.drainEvents() {
            switch event {
            case let .monsterAttack(monsterIndex, targetID, damage, blocked, dodged, guardID, knockedDown):
                guard let targetSlot = slot(of: targetID) else { continue }
                var hurt = RREnvelope()
                hurt.hurt.monsterIndex = UInt32(monsterIndex)
                hurt.hurt.damage = UInt32(damage)
                hurt.hurt.blocked = blocked
                hurt.hurt.dodged = dodged
                hurt.hurt.guardSlot = slot(of: guardID).map { UInt32($0 + 1) } ?? 0
                hurt.hurt.knockedDown = knockedDown
                if let peer = peer(of: targetID) { hub.send(hurt, to: peer, on: .ctrl) }
                if let guardID, let peer = peer(of: guardID) { hub.send(hurt, to: peer, on: .ctrl) }
                addScene(.attack(monsterIndex: monsterIndex, slot: targetSlot, damage: damage, blocked: blocked, dodged: dodged,
                                 guardSlot: slot(of: guardID), knockedDown: knockedDown))
            case let .poisonTick(monsterIndex, damage, _):
                addScene(.poison(monsterIndex: monsterIndex, damage: damage))
            case let .splash(_, damage, _):
                addScene(.splash(damage: damage))
            case let .catchPrompt(catchID, fromID, toID, windowMs):
                guard let peer = peer(of: toID) else { continue }
                var prompt = RREnvelope()
                prompt.catchPrompt.catchID = UInt32(catchID)
                prompt.catchPrompt.kind = .heal
                prompt.catchPrompt.fromSlot = UInt32(slot(of: fromID) ?? 0)
                prompt.catchPrompt.windowMs = UInt32(windowMs)
                hub.send(prompt, to: peer, on: .ctrl)
            case let .healed(fromID, toID, amount, quality):
                guard let toSlot = slot(of: toID) else { continue }
                var healed = RREnvelope()
                healed.healed.fromSlot = UInt32(slot(of: fromID) ?? toSlot)
                healed.healed.toSlot = UInt32(toSlot)
                healed.healed.amount = UInt32(amount)
                healed.healed.quality = quality?.proto ?? .unspecified
                for id in Set([fromID, toID]) { if let peer = peer(of: id) { hub.send(healed, to: peer, on: .ctrl) } }
                if amount > 0 { addScene(.healed(slot: toSlot, amount: amount, quality: quality)) }
            case let .heroDown(id):
                if let s = slot(of: id) { AppLog.log("P\(s + 1) knocked down") }
            case let .heroUp(id, _):
                if let s = slot(of: id) { addScene(.up(slot: s)) }
            case .lootDropped:
                break // shown from the snapshot
            case let .lootClaimed(lootID, itemWireID, playerID):
                var awarded = RREnvelope()
                awarded.itemAwarded.itemID = UInt32(lootID)
                awarded.itemAwarded.playerID = Data(hex: playerID) ?? Data()
                awarded.itemAwarded.itemType = itemWireID
                hub.broadcast(awarded, on: .ctrl)
                if let s = slot(of: playerID) { addScene(.loot(slot: s, name: catalog.lootNames[itemWireID] ?? "Loot")) }
            case let .roomCleared(roomIndex, clean, points):
                addScene(.cleared(clean: clean, points: points))
                AppLog.log("room \(roomIndex + 1) cleared\(clean ? " with no knockdowns (+\(points))" : "")")
            }
        }
    }

    /// One State per phone, tailored with its own power and hand (docs/02, "Network ticks").
    private func sendStates(_ view: RaidSnapshot) {
        guard let hub else { return }
        tick &+= 1
        let bySlot = players.values.sorted { $0.slot < $1.slot }
        let monsters: [RRMonsterState] = view.monsters.map { m in
            var ms = RRMonsterState()
            ms.id = m.wireID
            ms.hpPct = UInt32(m.hpPercent)
            ms.glow = m.glowing ? m.weakness.proto : .unspecified
            ms.frozen = m.frozen
            ms.poisoned = m.poisoned
            ms.marked = m.marked
            return ms
        }
        let heroes: [RRHeroState] = bySlot.compactMap { player in
            guard let seat = view.players.first(where: { $0.id == player.playerID }) else { return nil }
            var h = RRHeroState()
            h.slot = UInt32(player.slot)
            h.heroClass = catalog.heroClass(seat.classID)?.heroClass ?? .unspecified
            h.portraitID = UInt32(player.portraitID)
            h.hp = UInt32(max(0, seat.hp))
            h.maxHp = UInt32(seat.maxHp)
            h.downMs = UInt32(seat.downMs)
            h.shielded = seat.shielded
            h.guarded = seat.guardedBy != nil
            h.taunting = seat.taunting
            h.name = player.deviceName // the hero name from presence metadata (StreamHub names)
            return h
        }
        let loot: [RRLootDrop] = view.loot.map { l in
            var d = RRLootDrop()
            d.lootID = UInt32(l.lootID)
            d.itemID = l.itemWireID
            d.claimed = l.claimedBy != nil
            return d
        }
        for player in bySlot where player.connected {
            guard let seat = view.players.first(where: { $0.id == player.playerID }) else { continue }
            var envelope = RREnvelope()
            envelope.slot = UInt32(player.slot)
            envelope.state.tick = tick
            envelope.state.monsters = monsters
            envelope.state.heroHpPct = heroes.map { $0.maxHp == 0 ? 0 : $0.hp * 100 / $0.maxHp }
            envelope.state.yourPowerTenths = UInt32(seat.powerMilli / 100)
            envelope.state.hand = seat.hand
            envelope.state.heroes = heroes
            envelope.state.loot = loot
            envelope.state.score = UInt32(view.score)
            hub.send(envelope, to: player.peerKey, on: .live)
        }
    }

    // MARK: Messages

    private func handle(_ message: HubMessage) {
        guard let hub else { return }
        switch message.envelope.body {
        case .hello(let hello):
            guard hello.protocolVersion == StreamHub.protocolVersion else {
                AppLog.log("ignoring Hello with protocol \(hello.protocolVersion)")
                return
            }
            let playerID = hello.playerID.map { String(format: "%02x", $0) }.joined()
            guard let classID = RaidClass.id(for: hello.heroClass), let slot = slotFor(player: playerID) else { return }
            var player = players[slot] ?? TablePlayer(slot: slot, peerKey: message.peerKey, playerID: playerID,
                                                       deviceName: hub.shortName(message.peerKey),
                                                       classID: classID, portraitID: Int(hello.portraitID))
            player.peerKey = message.peerKey
            player.deviceName = hub.shortName(message.peerKey)
            player.classID = classID
            player.portraitID = Int(hello.portraitID)
            players[slot] = player
            rules.addPlayer(id: playerID, classID: classID, nowMs: nowMs)
            if message.topic == .ctrl {
                // A Hello on rr_ctrl starts a new session: the phone may have restarted and reused cast
                // ids, so forget the old ones (otherwise its casts are dropped as duplicates).
                recentCasts[playerID] = nil
                var welcome = RREnvelope()
                welcome.slot = UInt32(slot)
                welcome.welcome.slot = UInt32(slot)
                welcome.welcome.playerCount = UInt32(players.count)
                hub.send(welcome, to: message.peerKey, on: .ctrl)
                // A phone joining (or rejoining) a switched table follows the table's transports.
                if let mode = tableTransports { hub.send(Self.setTransports(mode), to: message.peerKey, on: .ctrl) }
                if rules.started { send(phaseTo: message.peerKey) }
                if autoStart && !rules.started { startRoom() }
            }
        case .cast(let cast):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            // Reliable is not once-only: dedupe by cast_id (docs/02, "Shared connection rules").
            var seen = recentCasts[player.playerID] ?? []
            if seen.contains(cast.castID) { return }
            seen.append(cast.castID)
            if seen.count > 64 { seen.removeFirst() }
            recentCasts[player.playerID] = seen

            var monsterIndex = -1
            var targetPlayer: String?
            switch cast.target.kind {
            case .monsterIndex(let i): monsterIndex = Int(i)
            case .heroSlot(let s): targetPlayer = players[Int(s)]?.playerID
            case nil: break
            }
            let outcome = rules.cast(playerID: player.playerID, cardWireID: cast.cardID, monsterIndex: monsterIndex,
                                     targetPlayerID: targetPlayer, nowMs: nowMs)
            var reply = RREnvelope()
            reply.castResult.castID = cast.castID
            reply.castResult.outcome = switch outcome.status {
            case .ok: .ok
            case .noPower: .noPower
            case .noTarget: .noTarget
            case .knockedDown: .knockedDown
            case .invalid: .invalid
            }
            reply.castResult.damage = UInt32(outcome.damage)
            reply.castResult.weakness = outcome.weakness
            reply.castResult.combo = outcome.combo
            reply.castResult.kill = outcome.killed
            reply.castResult.combos = outcome.combos.map(\.proto)
            reply.castResult.kills = UInt32(outcome.kills)
            reply.castResult.catchID = UInt32(outcome.catchID)
            hub.send(reply, to: message.peerKey, on: .ctrl)
            if outcome.status == .ok {
                let name = catalog.card(cast.cardID)?.name ?? "?"
                addScene(.cast(slot: player.slot, cardName: name, outcome: outcome, targetSlot: slot(of: outcome.targetPlayerID)))
                let combos = outcome.combos.map(\.title).joined(separator: " ")
                AppLog.log("P\(player.slot + 1) \(name) → \(outcome.damage)\(outcome.weakness ? " weakness" : "")\(combos.isEmpty ? "" : " " + combos)\(outcome.kills > 0 ? " KILL×\(outcome.kills)" : "")\(slot(of: outcome.targetPlayerID).map { " on P\($0 + 1)" } ?? "")")
            }
            handleRuleEvents()
        case .catchResult(let result):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            _ = rules.catchResult(playerID: player.playerID, catchID: Int(result.catchID), success: result.success,
                                  accuracy: result.accuracy, nowMs: nowMs)
            handleRuleEvents()
        case .itemClaim(let claim):
            guard let player = players.values.first(where: { $0.peerKey == message.peerKey }) else { return }
            // Raid loot: the host judges by arrival order (docs/01, "Treasure loot").
            _ = rules.claimLoot(playerID: player.playerID, lootID: Int(claim.itemID), nowMs: nowMs)
            handleRuleEvents()
        case .aim(let aim):
            guard let slot = players.values.first(where: { $0.peerKey == message.peerKey })?.slot else { return }
            players[slot]?.aiming = aim.cardID != 0
            players[slot]?.aimCard = aim.cardID
            if aim.cardID != 0 {
                players[slot]?.x = Double(min(max(aim.x, 0), 1))
                players[slot]?.y = Double(min(max(aim.y, 0), 1))
            }
        default:
            break
        }
    }

    private func send(phaseTo peer: String) {
        var envelope = RREnvelope()
        envelope.phase.phase = .room
        envelope.phase.roomIndex = UInt32(rules.snapshot(nowMs: nowMs).roomIndex)
        envelope.phase.wing = .fungalCavern
        envelope.phase.roomKind = rules.snapshot(nowMs: nowMs).kind.proto
        hub?.send(envelope, to: peer, on: .ctrl)
    }

    /// Same player id keeps its slot across reconnects; otherwise the lowest free slot 0–3.
    private func slotFor(player: String) -> Int? {
        if let slot = slotsByPlayer[player] { return slot }
        guard let free = (0..<4).first(where: { players[$0] == nil }) else { return nil }
        slotsByPlayer[player] = free
        return free
    }

    private func refreshConnected() {
        guard let hub else { return }
        let open = Set(hub.state.peers.filter { $0.openTopics.contains(.ctrl) }.map(\.peerKey))
        let now = Date()
        for (slot, player) in players {
            // Before the room starts, a player gone for 5 s gave up their seat (left the lobby). The
            // grace period matters: the hub's stream list only refreshes about once a second, so a
            // player who just said Hello can look disconnected for a moment.
            if open.contains(player.peerKey) {
                lostSince[player.playerID] = nil
            } else if !rules.started {
                let since = lostSince[player.playerID] ?? now
                lostSince[player.playerID] = since
                if now.timeIntervalSince(since) >= 5 {
                    players[slot] = nil
                    slotsByPlayer[player.playerID] = nil
                    lostSince[player.playerID] = nil
                    rules.removePlayer(id: player.playerID)
                    AppLog.log("\(player.deviceName) left the lobby")
                    continue
                }
            }
            if player.connected != open.contains(player.peerKey) { players[slot]?.connected = open.contains(player.peerKey) }
            // Presence may learn the device name after the Hello arrived.
            let name = hub.shortName(player.peerKey)
            if name != player.deviceName { players[slot]?.deviceName = name }
        }
    }

    // MARK: Transports (demo control)

    /// Tell every phone to switch transports, then switch the host.
    /// Phones go first, over the current links, so the command arrives before the host's links change.
    public func setTableTransports(_ mode: TransportMode, bootstrap: DittoBootstrap) {
        guard let hub else { return }
        tableTransports = mode
        hub.broadcast(Self.setTransports(mode), on: .ctrl)
        Task {
            try? await Task.sleep(nanoseconds: 400_000_000)
            await bootstrap.setTransports(mode)
        }
    }

    /// Demo tour: cycle the whole table through every mode, `secondsPerMode` each, until stopped.
    public private(set) var touring = false
    private var tourTask: Task<Void, Never>?
    public static let secondsPerMode: UInt64 = 20

    public func setTour(_ on: Bool, bootstrap: DittoBootstrap) {
        tourTask?.cancel()
        tourTask = nil
        touring = on
        guard on else { return }
        tourTask = Task { [weak self] in
            while !Task.isCancelled {
                for mode in TransportMode.allCases {
                    guard let self, !Task.isCancelled else { return }
                    self.setTableTransports(mode, bootstrap: bootstrap)
                    try? await Task.sleep(nanoseconds: Self.secondsPerMode * 1_000_000_000)
                }
            }
        }
    }

    static func setTransports(_ mode: TransportMode) -> RREnvelope {
        var envelope = RREnvelope()
        envelope.setTransports.mode = mode.proto
        return envelope
    }

    // MARK: tables document

    private var ditto: Ditto?

    /// A fresh join code (never the current one). The `tables` document keeps its `_id` and gets
    /// the new code, and the host's presence metadata follows. Seated players stay: they already
    /// talk to this host by peer key. Players who look up the old code no longer find the table.
    public func newJoinCode(bootstrap: DittoBootstrap) async {
        var code = Self.makeJoinCode()
        while code == joinCode { code = Self.makeJoinCode() }
        let old = joinCode
        joinCode = code
        AppLog.log("join code changed \(old) → \(code)")
        bootstrap.setHost(table: code) // mesh graph HOST · code
        if let ditto { await publishTable(ditto: ditto) }
    }

    private func publishTable(ditto: Ditto) async {
        let peerKey = ditto.presence.graph.localPeer.peerKey
        let doc: [String: Any?] = [
            "_id": ["eventId": Self.eventID, "tableNo": tableNo],
            "hostPeerKey": peerKey,
            "joinCode": joinCode,
            "status": "open",
            "updatedAt": ISO8601DateFormatter().string(from: Date()),
        ]
        do {
            try await ditto.store.execute(
                query: "INSERT INTO tables DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                arguments: ["doc": doc]
            )
            tablePublished = true
            AppLog.log("table \(Self.eventID):\(tableNo) published, code \(joinCode)")
        } catch {
            self.error = "Could not write the tables document: \(error.localizedDescription)"
        }
    }
}

extension Data {
    /// From lowercase hex ("0a1b…"); nil if malformed.
    init?(hex: String) {
        guard hex.count % 2 == 0 else { return nil }
        var bytes: [UInt8] = []
        var i = hex.startIndex
        while i < hex.endIndex {
            let j = hex.index(i, offsetBy: 2)
            guard let b = UInt8(hex[i..<j], radix: 16) else { return nil }
            bytes.append(b)
            i = j
        }
        self.init(bytes)
    }
}
