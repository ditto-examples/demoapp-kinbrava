@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRProto
import RRFormat

// 1v1 Arena (docs/07-prototype-plan.md, Phase 5): no host. Each phone owns its hero.
// - Lobby: `arenaMatches` documents (docs/02, "Documents"), `_id` {eventId, matchId}; `players` and
//   `results` are maps keyed by playerId, and each phone writes only its own key, so concurrent
//   joins merge without conflict (Ditto data-modeling skill: lenient MAP, per-key merge).
// - Streams: both phones bind; the smaller peer key connects and sends ArenaHello first.
// - ArenaState 10 Hz both ways (rr_live); ArenaCast → target applies → ArenaHit back (rr_ctrl).

public struct ArenaHeroSnapshot: Sendable, Equatable {
    public let hp: Int
    public let maxHp: Int
    public let powerMilli: Int
    public let hand: [UInt32]
    public let weakness: RaidElement
    public let glowing: Bool
    public let knockedOut: Bool
    public let hpPerMille: Int
    /// Shield Wall / Divine Shield / Shadowstep up.
    public let shielded: Bool
    /// Taunt: the next hit is partly reflected.
    public let reflecting: Bool
    public let poisoned: Bool
    public let marked: Bool

    public init(hp: Int, maxHp: Int, powerMilli: Int, hand: [UInt32], weakness: RaidElement, glowing: Bool, knockedOut: Bool, hpPerMille: Int,
                shielded: Bool = false, reflecting: Bool = false, poisoned: Bool = false, marked: Bool = false) {
        self.hp = hp; self.maxHp = maxHp; self.powerMilli = powerMilli; self.hand = hand
        self.weakness = weakness; self.glowing = glowing; self.knockedOut = knockedOut; self.hpPerMille = hpPerMille
        self.shielded = shielded; self.reflecting = reflecting; self.poisoned = poisoned; self.marked = marked
    }
}

public struct ArenaHitResult: Sendable {
    public let damage: Int
    public let weakness: Bool
    public let knockedOut: Bool
    public let blocked: Bool
    public let reflected: Int
    public init(damage: Int, weakness: Bool, knockedOut: Bool, blocked: Bool = false, reflected: Int = 0) {
        self.damage = damage; self.weakness = weakness; self.knockedOut = knockedOut; self.blocked = blocked; self.reflected = reflected
    }
}

// ArenaOutcome (win / lose / draw) lives in RRFormat (StatsRecords.swift), shared with the Arena record.

/// One phone's hero; implemented by the app over the shared Kotlin `ArenaHero`.
public protocol ArenaHeroRules: AnyObject {
    func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus
    func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult
    func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64)
    /// True for attack cards (sent as ArenaCast); self cards land on the caster.
    func sendsToOpponent(cardWireID: UInt32) -> Bool
    func snapshot(nowMs: Int64) -> ArenaHeroSnapshot
    var damageDealt: Int { get }
    var weaknessHits: Int { get }
}

/// Arena rules from the shared Kotlin code (`ArenaHero`, `ArenaRules`, Balance.arena).
public protocol ArenaRulesProvider: AnyObject {
    var matchMs: Int64 { get }
    var countdownMs: Int64 { get }
    func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules
    func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome
    func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool
}

/// An open match in the lobby.
public struct ArenaLobbyMatch: Identifiable, Sendable, Equatable {
    public var id: String { matchID }
    public let matchID: String
    public let creatorName: String
    public let creatorClass: String
    public let creatorPortrait: Int
}

/// The other player, from the match document and their ArenaState.
public struct ArenaOpponent: Sendable, Equatable {
    public let playerID: String
    public let peerKey: String
    public let name: String
    public let classID: String
    public let portraitID: Int
    public var hp = 0
    public var maxHp = 1
    public var powerTenths = 0
    /// Their glowing weakness, nil while dark.
    public var glow: RaidElement?
    public var knockedOut = false
    public var shielded = false
    /// Card they're dragging at us (ArenaAim), and when we last heard.
    public var incomingCard: UInt32 = 0
    public var incomingAt: Date = .distantPast
}

@MainActor
@Observable
public final class ArenaClient {
    public enum Phase: Equatable {
        case lobby
        case waiting(matchID: String)            // created, waiting for someone to join
        case connecting(matchID: String)         // two players, opening streams
        case countdown(until: Date)
        case live
        case finished(ArenaOutcome)
    }

    public private(set) var phase: Phase = .lobby
    public private(set) var openMatches: [ArenaLobbyMatch] = []
    public private(set) var opponent: ArenaOpponent?
    public private(set) var me: ArenaHeroSnapshot?
    public private(set) var lastResult: CastFeedback?
    public private(set) var lastHitTaken: CastFeedback?
    public private(set) var hub: StreamHub?
    public private(set) var matchID: String?
    public private(set) var error: String?
    /// The match document's `seed` (1…1,000,000, written by `create`); both phones read the same one, so
    /// `ArenaStage.forSeed` gives them the same arena. 0 until the document is read, when it has no seed (an older
    /// client), and after `leave()`. Kotlin twin: `ArenaClient.UiState.seed`.
    public private(set) var seed: Int = 0
    public private(set) var liveSince: Date?
    /// The selected hero's name (CharacterRoster), shown to opponents in the lobby.
    public var playerName: String?
    /// The selected hero's id (`HeroCharacter.id`): sent in ArenaHello, and the key of this phone's `arenaResults` record.
    public var heroID: String = ""
    /// This phone's own event name (System Configuration): in the Arena each phone stamps its record with its own.
    public var eventNameProvider: () -> String? = { nil }
    /// This phone's claim code for the last match (shown by the result screen; the code never leaves the phone).
    public private(set) var lastClaim: LocalClaim?

    public static let eventID = TableHost.eventID

    private var ditto: Ditto?
    private var catalog: RaidCatalog?
    private var provider: ArenaRulesProvider?
    private var hero: ArenaHeroRules?
    private var playerID = ""
    private var classID = "warrior"
    private var portraitID = 1
    private var subscription: DittoSyncSubscription?
    private var lobbyObserver: DittoStoreObserver?
    private var matchObserver: DittoStoreObserver?
    private var consumer: Task<Void, Never>?
    private var loop: Task<Void, Never>?
    private var nextCastID: UInt32 = 1
    private var pending: [UInt32: RaidCard] = [:]
    private var seenCasts: [UInt32] = []
    private var aimCard: UInt32 = 0
    private var aimProgress: Float = 0
    private var stopsToSend = 0
    private var resultsWritten = false
    private let startUptime = DispatchTime.now().uptimeNanoseconds
    private let autoPlay = ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1"
    private var lastAutoCast = Date.distantPast
    /// The opponent's hero id and bot mode, from their ArenaHello.
    private var opponentHeroID = ""
    private var opponentBot = false

    public init() {}

    var nowMs: Int64 { Int64((DispatchTime.now().uptimeNanoseconds - startUptime) / 1_000_000) }

    public var catalogCards: RaidCatalog? { catalog }

    public func attach(ditto: Ditto?, catalog: RaidCatalog, provider: ArenaRulesProvider, playerID: Data) {
        guard let ditto, self.ditto == nil else { return }
        self.ditto = ditto
        self.catalog = catalog
        self.provider = provider
        self.playerID = playerID.map { String(format: "%02x", $0) }.joined()
        do {
            // One stable subscription for the event's matches (sync-subscriptions skill).
            subscription = try ditto.sync.registerSubscription(
                query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId",
                arguments: ["eventId": Self.eventID]
            )
            let myID = self.playerID
            lobbyObserver = try ditto.store.registerObserver(
                query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND status = 'lobby'",
                arguments: ["eventId": Self.eventID]
            ) { @Sendable [weak self] result in
                let cutoff = Int(Date().timeIntervalSince1970 * 1000) - 10 * 60 * 1000
                let matches: [ArenaLobbyMatch] = result.items.compactMap { item in
                    let v = item.value
                    guard let id = ((v["_id"] ?? nil) as? [String: Any?])?["matchId"] as? String,
                          let players = (v["players"] ?? nil) as? [String: Any?], players.count == 1,
                          players[myID] == nil,
                          ((v["createdAt"] ?? nil) as? NSNumber)?.intValue ?? 0 > cutoff,
                          let creator = players.values.first as? [String: Any?] else { return nil }
                    return ArenaLobbyMatch(matchID: id,
                                           creatorName: (creator["name"] ?? nil) as? String ?? "?",
                                           creatorClass: (creator["heroClass"] ?? nil) as? String ?? "?",
                                           creatorPortrait: ((creator["portraitId"] ?? nil) as? NSNumber)?.intValue ?? 1)
                }.sorted { $0.matchID < $1.matchID }
                Task { @MainActor [weak self] in self?.openMatches = matches }
            }
        } catch {
            self.error = "Arena lobby failed: \(error.localizedDescription)"
        }
    }

    // MARK: Lobby

    private func entry(peerKey: String) -> [String: Any?] {
        ["name": playerName ?? ditto?.presence.graph.localPeer.deviceName ?? "?", "portraitId": portraitID,
         "peerKey": peerKey, "heroClass": classID, "team": 0]
    }

    public func create(classID: String, portraitID: Int) {
        guard let ditto, phase == .lobby else { return }
        self.classID = classID; self.portraitID = portraitID
        let id = TableHost.makeJoinCode()
        let doc: [String: Any?] = [
            "_id": ["eventId": Self.eventID, "matchId": id],
            "format": "1v1",
            "status": "lobby",
            "seed": Int.random(in: 1...1_000_000),
            "createdAt": Int(Date().timeIntervalSince1970 * 1000),
            "players": [playerID: entry(peerKey: ditto.presence.graph.localPeer.peerKey)],
        ]
        write(doc)
        enterMatch(id)
        phase = .waiting(matchID: id)
    }

    public func join(_ match: ArenaLobbyMatch, classID: String, portraitID: Int) {
        guard let ditto, phase == .lobby else { return }
        self.classID = classID; self.portraitID = portraitID
        // Upsert only my own key: `players` is a MAP, so the creator's key survives the merge.
        write(["_id": ["eventId": Self.eventID, "matchId": match.matchID],
               "players": [playerID: entry(peerKey: ditto.presence.graph.localPeer.peerKey)]])
        enterMatch(match.matchID)
        phase = .connecting(matchID: match.matchID)
    }

    /// Debug/test runs: RR_ARENA=create|join.
    public func autoStartIfRequested(classID: String, portraitID: Int) {
        switch ProcessInfo.processInfo.environment["RR_ARENA"] {
        case "create": create(classID: classID, portraitID: portraitID)
        case "join":
            Task { @MainActor [weak self] in
                while let self, self.phase == .lobby {
                    if let match = self.openMatches.first { self.join(match, classID: classID, portraitID: portraitID); return }
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        default: break
        }
    }

    /// CLEAR PLAYERS FROM DEVICE: the phone's fresh player id (the `arenaMatches` key and ArenaHello) from now on.
    public func setPlayerID(_ id: Data) {
        playerID = id.map { String(format: "%02x", $0) }.joined()
    }

    public func leave() {
        matchObserver?.cancel(); matchObserver = nil
        loop?.cancel(); loop = nil
        consumer?.cancel(); consumer = nil
        hub?.close(); hub = nil
        if case .waiting(let id) = phase { write(["_id": ["eventId": Self.eventID, "matchId": id], "status": "cancelled"]) }
        opponent = nil; me = nil; hero = nil; matchID = nil; liveSince = nil
        lastResult = nil; lastHitTaken = nil; resultsWritten = false; pending = [:]; seenCasts = []
        opponentHeroID = ""; opponentBot = false; lastClaim = nil; seed = 0
        phase = .lobby
    }

    private func write(_ doc: [String: Any?]) {
        guard let ditto else { return }
        Task {
            do {
                try await ditto.store.execute(query: "INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", arguments: ["doc": doc])
            } catch {
                await MainActor.run { self.error = "Arena write failed: \(error.localizedDescription)" }
            }
        }
    }

    private func enterMatch(_ id: String) {
        guard let ditto else { return }
        matchID = id
        let myID = playerID
        matchObserver = try? ditto.store.registerObserver(
            query: "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId AND _id.matchId = :matchId",
            arguments: ["eventId": Self.eventID, "matchId": id]
        ) { @Sendable [weak self] result in
            guard let v = result.items.first?.value else { return }
            let seed = ((v["seed"] ?? nil) as? NSNumber)?.intValue ?? 0
            Task { @MainActor [weak self] in
                guard let self, self.matchID == id, self.seed != seed else { return }
                self.seed = seed
            }
            guard let players = (v["players"] ?? nil) as? [String: Any?] else { return }
            let others: [(String, String, String, String, Int)] = players.compactMap { key, value in
                guard key != myID, let p = value as? [String: Any?], let peer = (p["peerKey"] ?? nil) as? String else { return nil }
                return (key, peer, (p["name"] ?? nil) as? String ?? "?", (p["heroClass"] ?? nil) as? String ?? "warrior",
                        ((p["portraitId"] ?? nil) as? NSNumber)?.intValue ?? 1)
            }
            let status = (v["status"] ?? nil) as? String ?? ""
            Task { @MainActor [weak self] in
                guard let self, let o = others.sorted(by: { $0.0 < $1.0 }).first else { return }
                self.found(opponent: ArenaOpponent(playerID: o.0, peerKey: o.1, name: o.2, classID: o.3, portraitID: o.4), status: status)
            }
        }
    }

    private func found(opponent: ArenaOpponent, status: String) {
        guard self.opponent == nil, let ditto, let provider, let matchID else { return }
        self.opponent = opponent
        if case .waiting = phase {
            // Creator: take the match out of the lobby list.
            write(["_id": ["eventId": Self.eventID, "matchId": matchID], "status": "live"])
        }
        phase = .connecting(matchID: matchID)

        let hub = StreamHub(ditto: ditto, role: .arena)
        let hello = arenaHello()
        hub.helloProvider = { _ in hello }
        self.hub = hub
        consumer = Task { [weak self] in
            for await message in hub.messages { self?.handle(message) }
        }
        do { try hub.bind() } catch { self.error = "Bind failed: \(error.localizedDescription)" }
        let myKey = ditto.presence.graph.localPeer.peerKey
        if provider.iConnect(myPeerKey: myKey, theirPeerKey: opponent.peerKey) {
            hub.connect(to: opponent.peerKey) // smaller peer key connects and says hello first
        }
    }

    private func arenaHello() -> RREnvelope {
        var e = RREnvelope()
        e.arenaHello.playerID = Data(stride(from: 0, to: playerID.count, by: 2).compactMap {
            let start = playerID.index(playerID.startIndex, offsetBy: $0)
            return UInt8(playerID[start..<playerID.index(start, offsetBy: 2)], radix: 16)
        })
        e.arenaHello.heroClass = catalog?.heroClass(classID)?.heroClass ?? .warrior
        e.arenaHello.team = 0
        e.arenaHello.matchID = matchID ?? ""
        e.arenaHello.protocolVersion = StreamHub.protocolVersion
        e.arenaHello.portraitID = UInt32(portraitID)
        e.arenaHello.format = .arenaFormat1V1
        e.arenaHello.heroID = heroID
        e.arenaHello.botMode = autoPlay
        return e
    }

    // MARK: Match

    private func beginCountdown() {
        guard case .connecting = phase, let provider else { return }
        let until = Date().addingTimeInterval(Double(provider.countdownMs) / 1000)
        phase = .countdown(until: until)
        loop = Task { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(provider.countdownMs) * 1_000_000)
            guard let self else { return }
            self.hero = provider.makeHero(classID: self.classID, startMs: self.nowMs)
            self.liveSince = Date()
            self.phase = .live
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 66_000_000) // ~15 Hz: aim; state every other tick (~10 Hz)
                n += 1
                self.tickLive(sendState: n % 3 != 0)
            }
        }
    }

    private func tickLive(sendState: Bool) {
        guard let hub, let hero, let opponent, let provider else { return }
        let now = nowMs
        let mine = hero.snapshot(nowMs: now)
        me = mine
        if sendState {
            var e = RREnvelope()
            e.arenaState.hp = UInt32(mine.hp)
            e.arenaState.maxHp = UInt32(mine.maxHp)
            e.arenaState.powerTenths = UInt32(mine.powerMilli / 100)
            e.arenaState.glow = mine.glowing ? mine.weakness.proto : .unspecified
            e.arenaState.knockedOut = mine.knockedOut
            e.arenaState.shielded = mine.shielded
            hub.send(e, to: opponent.peerKey, on: .live)
        }
        // ArenaAim: only to the phone being aimed at (docs/02 topic table).
        if aimCard != 0 || stopsToSend > 0 {
            var e = RREnvelope()
            e.arenaAim.cardID = aimCard
            e.arenaAim.progress = aimProgress
            if aimCard == 0 { stopsToSend -= 1 }
            hub.send(e, to: opponent.peerKey, on: .live)
        }
        if phase == .live {
            let timeUp = (liveSince.map { Date().timeIntervalSince($0) * 1000 } ?? 0) >= Double(provider.matchMs)
            if mine.knockedOut || opponent.knockedOut || timeUp { finish() }
            autoPlayTick(mine)
        }
    }

    private func finish() {
        guard let hero, let opponent, let provider, let matchID, phase == .live else { return }
        let mine = hero.snapshot(nowMs: nowMs)
        let outcome = provider.outcome(myHpPerMille: mine.hpPerMille, myKo: mine.knockedOut,
                                       theirHpPerMille: opponent.maxHp > 0 ? opponent.hp * 1000 / opponent.maxHp : 0,
                                       theirKo: opponent.knockedOut)
        phase = .finished(outcome)
        if !resultsWritten {
            resultsWritten = true
            // My own key in `results` only (conflict-free map merge).
            write(["_id": ["eventId": Self.eventID, "matchId": matchID], "status": "done",
                   "results": [playerID: ["placed": outcome == .win ? 1 : 2, "kos": opponent.knockedOut ? 1 : 0,
                                          "damage": hero.damageDealt, "weaknessHits": hero.weaknessHits]]])
            AppLog.log("arena \(matchID) finished: \(outcome.rawValue), dealt \(hero.damageDealt), weakness hits \(hero.weaknessHits)")
            saveRecord(matchID: matchID, outcome: outcome, hpLeft: mine.hp, damage: hero.damageDealt, opponent: opponent)
        }
    }

    /// This phone's `arenaResults` record (one per match per side; the leaderboard joins the pair by match id) and its
    /// claim code: a fresh code per match, kept on this phone (`ClaimBook`); only its hash goes in the record. A bot
    /// (RR_AUTOPLAY) gets no code. Hashing and the write run off the main actor and never hold up the result screen.
    private func saveRecord(matchID: String, outcome: ArenaOutcome, hpLeft: Int, damage: Int, opponent: ArenaOpponent) {
        guard let ditto else { return }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let event = eventNameProvider()
        let mySide = Stats.ArenaSide(heroId: heroID.isEmpty ? playerID : heroID, deviceCode: DeviceCode.current,
                                     characterName: playerName ?? "?", classId: classID, portraitId: portraitID)
        let theirSide = Stats.ArenaSide(heroId: opponentHeroID.isEmpty ? opponent.playerID : opponentHeroID,
                                        deviceCode: hub?.deviceCode(opponent.peerKey) ?? "", characterName: opponent.name,
                                        classId: opponent.classID, portraitId: opponent.portraitID)
        let bots = autoPlay || opponentBot
        var claim: LocalClaim?
        if !autoPlay {
            claim = ClaimBook().addArena(matchId: matchID, heroId: mySide.heroId, characterName: mySide.characterName,
                                         classId: classID, portraitId: portraitID, eventName: event, outcome: outcome.rawValue,
                                         hpLeft: hpLeft, damage: damage, opponentName: opponent.name, atMs: now)
            lastClaim = claim
        }
        let code = claim?.code
        Task.detached {
            let start = DispatchTime.now().uptimeNanoseconds
            let hash = code.flatMap { Stats.ClaimCode.digest(of: $0) }
            if let code, let hash { ClaimHashes.shared.put(code, hash) } // the result screen shows the code once the record holds it
            if code != nil {
                AppLog.log("stats: claim code hashed in \(String(format: "%.1f", Double(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000)) ms")
            }
            let record = Stats.ArenaRecord(matchId: matchID, playedAtMs: now, eventName: event, me: mySide, opponent: theirSide,
                                           outcome: outcome, hpLeft: hpLeft, damageDealt: damage, hasBots: bots, codeHash: hash)
            StatsSync.write(record.writeDocument, into: Stats.Collections.arenaResults, ditto: ditto,
                            label: "\(matchID)/\(mySide.heroId) (\(outcome.rawValue)\(bots ? ", bots" : "")\(hash == nil ? ", no code" : ""))")
        }
    }

    private func handle(_ message: HubMessage) {
        guard let hub, var opponent, message.peerKey == opponent.peerKey else { return }
        switch message.envelope.body {
        case .arenaHello(let hello):
            guard hello.matchID == matchID, hello.protocolVersion == StreamHub.protocolVersion else { return }
            if !hello.heroID.isEmpty { opponentHeroID = hello.heroID }
            opponentBot = hello.botMode
            // Accepting side answers on the same topic so both know the pair is up.
            if message.topic == .ctrl, let provider, let ditto,
               !provider.iConnect(myPeerKey: ditto.presence.graph.localPeer.peerKey, theirPeerKey: opponent.peerKey) {
                hub.send(arenaHello(), to: opponent.peerKey, on: .ctrl)
            }
            if message.topic == .ctrl { beginCountdown() }
        case .arenaState(let s):
            opponent.hp = Int(s.hp)
            opponent.maxHp = max(1, Int(s.maxHp))
            opponent.powerTenths = Int(s.powerTenths)
            opponent.glow = RaidElement(proto: s.glow)
            opponent.knockedOut = s.knockedOut
            opponent.shielded = s.shielded
            self.opponent = opponent
        case .arenaAim(let aim):
            opponent.incomingCard = aim.cardID
            opponent.incomingAt = aim.cardID == 0 ? .distantPast : Date()
            self.opponent = opponent
        case .arenaCast(let cast):
            guard let hero, phase == .live else { return }
            if seenCasts.contains(cast.castID) { return } // reliable isn't once-only
            seenCasts.append(cast.castID)
            if seenCasts.count > 64 { seenCasts.removeFirst() }
            let hit = hero.receiveHit(cardWireID: cast.cardID, multiplier: cast.multiplier, nowMs: nowMs)
            var e = RREnvelope()
            e.arenaHit.castID = cast.castID
            e.arenaHit.hpChange = -Int32(hit.damage)
            e.arenaHit.weakness = hit.weakness
            e.arenaHit.knockedOut = hit.knockedOut
            e.arenaHit.blocked = hit.blocked
            e.arenaHit.reflected = UInt32(hit.reflected)
            hub.send(e, to: opponent.peerKey, on: .ctrl)
            let name = catalog?.card(cast.cardID)?.name ?? "a card"
            let text = hit.blocked ? "Blocked \(opponent.name)'s \(name)!"
                : "\(opponent.name) hit you with \(name): \(NumberText.grouped(hit.damage))\(hit.weakness ? " · WEAKNESS" : "")\(hit.reflected > 0 ? " · reflected \(hit.reflected)" : "")"
            lastHitTaken = CastFeedback(id: cast.castID, text: text, good: hit.blocked, combo: hit.weakness)
            Haptics.hit(heavy: hit.weakness)
            if hit.knockedOut {
                var ko = RREnvelope()
                ko.arenaKo.knockedOutBy = Data(opponent.playerID.utf8)
                hub.send(ko, to: opponent.peerKey, on: .ctrl)
                finish()
            }
        case .arenaHit(let hit):
            guard let hero else { return }
            let card = pending.removeValue(forKey: hit.castID)
            let damage = Int(-hit.hpChange)
            hero.recordHit(cardWireID: card?.wireID ?? 0, damage: damage, weakness: hit.weakness, reflected: Int(hit.reflected), nowMs: nowMs)
            me = hero.snapshot(nowMs: nowMs)
            let text = hit.blocked ? "\(card?.name ?? "Cast"): blocked!"
                : "\(card?.name ?? "Cast") \(NumberText.grouped(damage))\(hit.weakness ? " · WEAKNESS ×3" : "")\(hit.reflected > 0 ? " · \(hit.reflected) reflected back" : "")\(hit.knockedOut ? " · KO!" : "")"
            lastResult = CastFeedback(id: hit.castID, text: text, good: !hit.blocked, combo: hit.weakness)
            if hit.knockedOut { opponent.knockedOut = true; self.opponent = opponent; finish() }
        case .arenaKo:
            // Sent by the phone that was knocked out.
            opponent.knockedOut = true
            self.opponent = opponent
            finish()
        default:
            break
        }
    }

    // MARK: Casting and aiming

    public func cast(_ card: RaidCard) {
        guard let hub, let hero, let opponent, phase == .live else { return }
        switch hero.prepareCast(cardWireID: card.wireID, nowMs: nowMs) {
        case .ok where !hero.sendsToOpponent(cardWireID: card.wireID):
            // Shields, dodges, taunts and heals land on me; nothing to send.
            me = hero.snapshot(nowMs: nowMs)
            lastResult = CastFeedback(id: 0, text: "\(card.name)!", good: true, combo: false)
        case .ok:
            let id = nextCastID
            nextCastID &+= 1
            var e = RREnvelope()
            e.arenaCast.castID = id
            e.arenaCast.cardID = card.wireID
            e.arenaCast.multiplier = 1.0
            if hub.send(e, to: opponent.peerKey, on: .ctrl) { pending[id] = card }
            me = hero.snapshot(nowMs: nowMs)
        case .noPower:
            lastResult = CastFeedback(id: 0, text: "\(card.name): not enough power", good: false, combo: false)
        default:
            break
        }
    }

    /// While a card is dragged at the opponent; progress 0…1 (how far up).
    public func aim(card: UInt32, progress: Double) {
        aimCard = card
        aimProgress = Float(min(max(progress, 0), 1))
    }

    public func endAim() {
        aimCard = 0
        stopsToSend = 3
    }

    public var incomingWarning: RaidCard? {
        guard let o = opponent, o.incomingCard != 0, Date().timeIntervalSince(o.incomingAt) < 0.5 else { return nil }
        return catalog?.card(o.incomingCard)
    }

    public var secondsLeft: Int {
        guard let liveSince, let provider else { return 0 }
        return max(0, Int((Double(provider.matchMs) / 1000 - Date().timeIntervalSince(liveSince)).rounded(.up)))
    }

    private func autoPlayTick(_ mine: ArenaHeroSnapshot) {
        guard autoPlay, let catalog, let opponent, Date().timeIntervalSince(lastAutoCast) > 1.5 else { return }
        let power = Double(mine.powerMilli) / 1000
        let hand = mine.hand.compactMap { catalog.card($0) }.filter { Double($0.cost) <= power }
        let defend = mine.hpPerMille < 500 && !mine.shielded ? hand.first(where: { !$0.isAttack }) : nil
        guard let pick = defend ?? hand.first(where: { $0.isAttack && $0.element != nil && $0.element == opponent.glow })
            ?? (power >= 6 ? hand.filter(\.isAttack).max { $0.damage < $1.damage } : nil) else { return }
        lastAutoCast = Date()
        aim(card: pick.wireID, progress: 1)
        cast(pick)
        endAim()
    }
}
