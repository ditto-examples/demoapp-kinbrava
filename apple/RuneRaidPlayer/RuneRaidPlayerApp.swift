import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidPlayerApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var client = TableClient()
    @State private var arena = ArenaClient()
    @State private var roster = CharacterRoster()

    var body: some Scene {
        WindowGroup {
            PlayerView(client: client, arena: arena, roster: roster, status: dittoBootstrap.status, bootstrap: dittoBootstrap)
                .launchSplash() // Kinbrava Mesh / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
                #if os(macOS)
                // Below this the one-column battle can't fit the hand (the window is resizable).
                .frame(minWidth: 360, minHeight: 640)
                #endif
                .task {
                    // Name rules from the shared Kotlin rules (PlayerNames).
                    roster.cleanName = { PlayerNames.shared.clean(raw: $0) }
                    roster.nameProblem = { PlayerNames.shared.problem(name: $0) }
                    let bootstrap = dittoBootstrap, client = client, arena = arena
                    roster.onSelect = { hero in
                        client.classID = hero.classID
                        client.portraitID = hero.portraitID
                        client.heroName = hero.name
                        client.heroID = hero.id // Hello: the host's run record keys the row by it (event stats)
                        arena.playerName = hero.name
                        arena.heroID = hero.id
                        bootstrap.setPlayer(name: hero.name, classID: hero.classID, portraitID: hero.portraitID)
                    }
                    roster.onClear = { bootstrap.clearPlayer(); arena.playerName = nil; arena.heroID = ""; client.heroID = ""; client.heroName = "" }
                    // In the Arena each phone stamps its record with its own event (System Configuration).
                    arena.eventNameProvider = { client.settings.effective.event.eventName }
                    dittoBootstrap.status.installStatsRules(SharedStatsRules()) // MY CODES, the prize code card and the leaderboard
                    roster.announce() // before start: the first presence handshake already carries the name
                    AppLog.log("\(RuneRaidRules.shared.banner())")
                    DebugSnapshots.startIfRequested()
                    await dittoBootstrap.start()
                    let catalog = RaidCatalog.shared(Balance.companion.default_)
                    client.botFactory = { level, classID in SharedBotEngine(level: level, classID: classID) }
                    client.attach(bootstrap: dittoBootstrap, catalog: catalog)
                    // RR_AUTOPLAY=1 (test runs): bot mode on, Good, as hero "Bot <Class>" (Raid only).
                    if ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1", ProcessInfo.processInfo.environment["RR_ARENA"] == nil {
                        let classID = client.classID
                        let name = "Bot \(catalog.heroClass(classID)?.name ?? classID)"
                        if let hero = roster.characters.first(where: { $0.name == name }) { roster.select(hero.id) }
                        else { let hero = HeroCharacter(name: name, classID: classID, portraitID: Portraits.ids.randomElement() ?? 1); roster.save(hero); roster.select(hero.id) }
                        let code = ProcessInfo.processInfo.environment["RR_JOIN_CODE"]
                        client.startBot(BotSettings(level: .good, classID: classID, joinCode: code), remember: false) // this launch only
                    }
                    arena.attach(ditto: dittoBootstrap.ditto, catalog: catalog, provider: SharedArenaRules(), playerID: client.playerIDData)
                    arena.autoStartIfRequested(classID: client.classID, portraitID: client.portraitID)
                    // RR_ARENA_MOCK=2v2 (test runs, this launch only, never saved): the look-only 2v2 duel, no networking.
                    if let kind = ProcessInfo.processInfo.environment["RR_ARENA_MOCK"] { arena.startMock(kind, classID: client.classID) }
                }
        }
    }
}

extension RaidCatalog {
    /// Card, class, monster, loot and ability names from the shared Balance (balance/balance.json).
    static func shared(_ balance: Balance) -> RaidCatalog {
        RaidCatalog(
            cards: balance.cards.map { c in
                RaidCard(wireID: UInt32(c.wireId), name: c.name, cost: Int(c.cost),
                         element: c.element.flatMap { RaidElement(kotlinName: $0.name) }, damage: Int(c.damage),
                         freezes: c.freezeMs > 0, shatters: c.shatters, targetsAll: c.targetsAll,
                         target: RaidCardTarget(kotlinName: c.target.name),
                         summary: CardText.shared.summary(card: c, heal: balance.heal), targetHint: CardText.shared.targetHint(card: c), cardID: c.id,
                         revive: c.revive, healCatch: c.healCatch)
            },
            classes: balance.classes.map { RaidClass(id: $0.id, name: $0.name, powerName: $0.powerName, role: $0.role) },
            monsterNames: Dictionary(uniqueKeysWithValues: balance.monsters.map { (UInt32($0.wireId), $0.name) }),
            lootNames: Dictionary(uniqueKeysWithValues: balance.loot.map { (UInt32($0.wireId), $0.name) }),
            powerMax: Int(balance.power.max),
            refillPerSecond: Int(balance.power.refillPerSecond),
            healWindowMs: Int(balance.heal.windowMs),
            beltSlots: Int(balance.raid.beltSlots),
            reviveWindowMs: Dictionary(uniqueKeysWithValues: balance.raid.reviveWindowMs.map { (k, v) in
                (k == .easy ? RaidDifficulty.easy : (k == .hard ? .hard : .normal), Int(truncating: v))
            }),
            // Telegraph names, kinds and counters text (shared AbilityText), and the Interrupt button's wire id.
            abilities: Dictionary(uniqueKeysWithValues: balance.abilities.map { a in
                (UInt32(a.wireId), RaidAbility(wireID: UInt32(a.wireId), name: a.name,
                                               kind: a.kind == .slam ? .slam : (a.kind == .heal ? .heal : .charge),
                                               signature: a.signature, counters: AbilityText.shared.counters(def: a), counts: Int(a.counts)))
            }),
            // Placeholder art: a boss is drawn with its wing's elite (balance `art`).
            monsterArt: Dictionary(uniqueKeysWithValues: balance.monsters.compactMap { m in
                m.art.map { art in (UInt32(m.wireId), UInt32(balance.monster(id: art).wireId)) }
            }),
            interruptWireID: UInt32(balance.raid.interruptWireId),
            healCatchText: CardText.shared.healCatch(heal: balance.heal),
            // Room results: the wing's name in the title, and the power the next room starts with.
            wingNames: Dictionary(uniqueKeysWithValues: balance.wings.map { ($0.id, $0.name) }),
            betweenRoomPower: Int(balance.raid.betweenRoomPower),
            // Always Rock's three-count (shared AbilityCounts), for the animated monster's beats.
            beatStartsMs: { wireID, windupMs in
                guard let def = Balance.companion.default_.abilities.first(where: { $0.wireId == Int32(truncatingIfNeeded: wireID) })
                else { return [] }
                return AbilityCounts.shared.beatStartsMs(def: def, windupMs: windupMs).map { $0.int64Value }
            }
        )
    }
}

/// RRNet's Arena protocols over the shared Kotlin `ArenaHero` / `ArenaRules` (shared/…/rules/Arena.kt).
final class SharedArenaRules: ArenaRulesProvider {
    private let balance = Balance.companion.default_
    var matchMs: Int64 { balance.arena.matchMs }
    var countdownMs: Int64 { balance.arena.countdownMs }
    var rulesVersion: Int { Int(balance.version) }

    func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules {
        SharedArenaHero(ArenaHero(balance: balance, classId: classID, startMs: startMs))
    }

    func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome {
        switch ArenaRules.shared.result(myHpPerMille: Int32(myHpPerMille), myKo: myKo, theirHpPerMille: Int32(theirHpPerMille), theirKo: theirKo) {
        case .win: return .win
        case .lose: return .lose
        default: return .draw
        }
    }

    func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool {
        ArenaRules.shared.iConnect(myPeerKey: myPeerKey, theirPeerKey: theirPeerKey)
    }

    func makeWitness(theirClassID: String) -> ArenaWitnessRules? {
        guard balance.classes.contains(where: { $0.id == theirClassID }) else { return nil }
        return SharedArenaWitness(ArenaWitness(balance: balance, theirClassId: theirClassID))
    }

    func makeBot() -> ArenaBotRules? { SharedArenaBot(ArenaBot(balance: balance, staleAfter: ArenaBot.companion.STALE_AFTER_CASTS)) }
}

/// RRNet's `ArenaBotRules` over the shared Kotlin `ArenaBot` (shared/…/rules/ArenaBot.kt).
final class SharedArenaBot: ArenaBotRules {
    private let bot: ArenaBot
    init(_ bot: ArenaBot) { self.bot = bot }

    func pick(hand: [UInt32], powerMilli: Int, hpPerMille: Int, shielded: Bool, opponentGlow: RaidElement?) -> UInt32? {
        bot.pickByGlowName(hand: hand.map { KotlinInt(int: Int32(truncatingIfNeeded: $0)) }, powerMilli: Int32(powerMilli),
                           hpPerMille: Int32(hpPerMille), shielded: shielded, opponentGlow: opponentGlow?.rawValue.uppercased())
            .map { UInt32(truncatingIfNeeded: $0.int32Value) }
    }
}

/// RRNet's `ArenaWitnessRules` over the shared Kotlin `ArenaWitness` (shared/…/rules/ArenaWitness.kt). Translation only.
final class SharedArenaWitness: ArenaWitnessRules {
    private let witness: ArenaWitness
    init(_ witness: ArenaWitness) { self.witness = witness }
    private func i32(_ v: UInt32) -> Int32 { Int32(truncatingIfNeeded: v) }

    func iCast(castID: UInt32, cardWireID: UInt32, multiplier: Float, localMs: Int64) {
        witness.iCast(castId: i32(castID), cardWireId: i32(cardWireID), multiplier: multiplier, localMs: localMs)
    }

    func iAnswered(theirCastID: UInt32, damage: Int, weakness: Bool, reflected: Int, localMs: Int64) {
        witness.iAnswered(theirCastId: i32(theirCastID), damage: Int32(clamping: damage), weakness: weakness,
                          reflected: Int32(clamping: reflected), localMs: localMs)
    }

    func theyCast(seq: UInt32, atMs: Int64, castID: UInt32, cardWireID: UInt32, localMs: Int64) {
        witness.theyCast(seq: i32(seq), atMs: atMs, castId: i32(castID), cardWireId: i32(cardWireID), localMs: localMs)
    }

    func theyTook(seq: UInt32, atMs: Int64, myCastID: UInt32, claimed: ArenaHitResult, localMs: Int64) -> ArenaHitResult {
        let c = ArenaHitOutcome(damage: Int32(clamping: claimed.damage), weakness: claimed.weakness, knockedOut: claimed.knockedOut,
                                blocked: claimed.blocked, reflected: Int32(clamping: claimed.reflected))
        let r = witness.theyTook(seq: i32(seq), atMs: atMs, myCastId: i32(myCastID), claimed: c, localMs: localMs)
        return ArenaHitResult(damage: Int(r.damage), weakness: r.weakness, knockedOut: r.knockedOut, blocked: r.blocked, reflected: Int(r.reflected))
    }

    func theyRecorded(seq: UInt32, atMs: Int64, theirCastID: UInt32, localMs: Int64) {
        witness.theyRecorded(seq: i32(seq), atMs: atMs, theirCastId: i32(theirCastID), localMs: localMs)
    }

    func theirEnd(claim: RRFormat.ArenaEnd, atMs: Int64, logSeq: UInt32, localMs: Int64, matchMinusLocalMs: Int64, clockKnown: Bool) -> RRFormat.ArenaEnd {
        let e = witness.theirEnd(dead: claim.death != nil, stampMs: claim.death?.ms ?? 0, stampCounter: Int32(clamping: claim.death?.counter ?? 0),
                                 hpPerMille: Int32(clamping: claim.hpPerMille), atMs: atMs, logSeq: i32(logSeq), localMs: localMs,
                                 matchMinusLocalMs: matchMinusLocalMs, clockKnown: clockKnown)
        return RRFormat.ArenaEnd(death: e.death.map { RRFormat.Hlc(ms: $0.ms, counter: Int($0.counter)) }, hpPerMille: Int(e.hpPerMille))
    }

    var verified: Bool { witness.verified }
    var dispute: String? { witness.dispute }
}

final class SharedArenaHero: ArenaHeroRules {
    private let hero: ArenaHero
    init(_ hero: ArenaHero) { self.hero = hero }

    func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus {
        switch hero.prepareCast(cardWireId: Int32(truncatingIfNeeded: cardWireID), nowMs: nowMs) {
        case .ok: return .ok
        case .noPower: return .noPower
        default: return .invalid
        }
    }

    func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult {
        let r = hero.receiveHit(cardWireId: Int32(truncatingIfNeeded: cardWireID), multiplier: multiplier, nowMs: nowMs)
        return ArenaHitResult(damage: Int(r.damage), weakness: r.weakness, knockedOut: r.knockedOut, blocked: r.blocked, reflected: Int(r.reflected))
    }

    func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64) {
        hero.recordHit(cardWireId: Int32(truncatingIfNeeded: cardWireID), damage: Int32(damage), weakness: weakness,
                       reflected: Int32(reflected), nowMs: nowMs)
    }

    func voidKnockout() { hero.voidKnockout() }
    func testKnockOut(nowMs: Int64) { hero.testKnockOut(nowMs: nowMs) }
    func voidBlow(damage: Int, weakness: Bool) { hero.voidBlow(damage: Int32(clamping: damage), weakness: weakness) }

    func sendsToOpponent(cardWireID: UInt32) -> Bool { hero.sendsToOpponent(cardWireId: Int32(truncatingIfNeeded: cardWireID)) }

    func snapshot(nowMs: Int64) -> ArenaHeroSnapshot {
        let v = hero.view(nowMs: nowMs)
        return ArenaHeroSnapshot(hp: Int(v.hp), maxHp: Int(v.maxHp), powerMilli: Int(v.powerMilli),
                                 hand: v.hand.map { UInt32($0.intValue) },
                                 weakness: RaidElement(kotlinName: v.weakness.name) ?? .physical,
                                 glowing: v.glowing, knockedOut: v.knockedOut, hpPerMille: Int(v.hpPerMille),
                                 shielded: v.shielded, reflecting: v.reflecting, poisoned: v.poisoned, marked: v.marked)
    }

    var damageDealt: Int { Int(hero.damageDealt) }
    var weaknessHits: Int { Int(hero.weaknessHits) }
}

/// RRNet's `BotEngine` over the shared Kotlin `BotPlayer` (shared/…/bot/BotPlayer.kt).
@MainActor
final class SharedBotEngine: BotEngine {
    private let player: BotPlayer

    init(level: BotLevel, classID: String) {
        let skill: BotSkill = switch level {
        case .casual: .casual
        case .good: .good
        case .expert: .expert
        }
        player = BotPlayer(balance: Balance.companion.default_, skill: skill, classId: classID, seed: Int64.random(in: 1...Int64.max))
    }

    func onMessage(_ bytes: Data, nowMs: Int64) { player.onMessage(bytes: bytes.kotlinBytes, nowMs: nowMs) }

    func tick(nowMs: Int64) -> [(ctrl: Bool, bytes: Data)] {
        player.tick(nowMs: nowMs).map { ($0.topic == .ctrl, $0.bytes.data) }
    }

    var gestures: [BotGestureSnapshot] {
        player.gestures.map { g in
            let kind: BotGestureSnapshot.Kind = if g.kind == .card { .card }
                else if g.kind == .potion { .potion }
                else if g.kind == .loot { .loot }
                else if g.kind == .interrupt { .interrupt }
                else if g.kind == .continueRoom { .continueRoom } // the results screen's CONTINUE (wireID = the room index)
                else { .catchHeal }
            return BotGestureSnapshot(id: Int(g.id), kind: kind, wireID: UInt32(truncatingIfNeeded: g.wireId),
                                      targetMonster: g.targetMonster.map { Int($0.int32Value) }, targetHero: g.targetHero.map { Int($0.int32Value) },
                                      startMs: g.startMs, pressMs: g.pressMs, releaseMs: g.releaseMs, wobbleSeed: Int(g.wobbleSeed), hit: g.hit)
        }
    }

    func seated(slot: Int) { player.seated(slot: Int32(slot)) }
}

extension Data {
    var kotlinBytes: KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (i, b) in enumerated() { array.set(index: Int32(i), value: Int8(bitPattern: b)) }
        return array
    }
}

extension KotlinByteArray {
    var data: Data { Data((0..<size).map { UInt8(bitPattern: get(index: $0)) }) }
}

/// RRNet's `StatsRules` over the shared Kotlin stats rules (shared/…/stats: `Leaderboard`, `RecordLookup`, `Claims`,
/// `PhoneCodes`). Only translation lives here; the synced JSON is parsed once per change (`StatsData.version`).
/// Twin of the host app's (RuneRaidHostApp.swift).
final class SharedStatsRules: StatsRules {
    /// One parse of a `StatsData`, immutable once built: `StatsSync` makes it on its queue (`prepare`), the screens read it
    /// on the main thread, and neither ever sees the other half-way.
    private final class Parsed: @unchecked Sendable {
        let version: Int
        let runs: [RunRecord]
        let arena: [ArenaRecord]
        let claims: [ClaimRecord]
        let names: [String: String]
        init(_ data: StatsData) {
            version = data.version
            runs = RecordDocs.shared.runsFromJson(json: data.runs)
            arena = RecordDocs.shared.arenaResultsFromJson(json: data.arena)
            claims = RecordDocs.shared.claimsFromJson(json: data.claims)
            names = Leaderboard.shared.latestNames(runs: runs, arena: arena)
        }
    }
    private let lock = NSLock()
    private var cache: Parsed?

    /// The parse for `data`'s version, made outside the lock (a slow parse never blocks a reader of the older one).
    private func parse(_ data: StatsData) -> Parsed {
        if let c = lock.withLock({ cache }), c.version == data.version { return c }
        let made = Parsed(data)
        lock.withLock { if (cache?.version ?? -1) < made.version { cache = made } }
        return made
    }

    func prepare(_ data: StatsData) { _ = parse(data) }

    func boards(_ data: StatsData, event: String?) -> StatsBoards {
        let p = parse(data)
        let v = Leaderboard.shared.build(runs: p.runs, arena: p.arena, eventName: event)
        func player(_ p: PlayerRank) -> StatsPlayerRow {
            StatsPlayerRow(rank: Int(p.rank), heroKey: "\(p.heroId)@\(p.deviceCode)", name: p.name, classID: p.classId,
                           portraitID: Int(p.portraitId), value: Int(p.value), playedAtMs: p.playedAtMs, tableLabel: p.tableLabel,
                           difficulty: p.difficulty)
        }
        return StatsBoards(
            teams: v.teams.map { b in
                StatsDifficultyBoard(difficulty: b.difficulty, teams: b.teams.map { t in
                    StatsTeamRow(rank: Int(t.rank), names: t.names, score: Int(t.score), playedAtMs: t.playedAtMs,
                                 tableLabel: t.tableLabel, runID: "\(t.hostCode)/\(t.runId)")
                })
            },
            damage: v.damage.map(player), healing: v.healing.map(player),
            arena: v.arena.map { a in
                StatsArenaRow(rank: Int(a.rank), heroKey: "\(a.heroId)@\(a.deviceCode)", name: a.name, classID: a.classId,
                              portraitID: Int(a.portraitId), wins: Int(a.wins), matches: Int(a.matches), winPercent: Int(a.winPercent),
                              lastPlayedAtMs: a.lastPlayedAtMs)
            })
    }

    func lookup(codeHash: String, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return RecordLookup.shared.byCodeHash(codeHash: codeHash, runs: p.runs, arena: p.arena).map { hit($0, p) }
    }

    func search(name: String, fromMs: Int64, toMs: Int64, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return RecordLookup.shared.byName(query: name, fromMs: fromMs, toMs: toMs, runs: p.runs, arena: p.arena).map { hit($0, p) }
    }

    func codeStatus(recordID: String, codeHash: String?, _ data: StatsData) -> StatsCodeStatus {
        let p = parse(data)
        let s = PhoneCodes.shared.status(recordId: recordID, codeHash: codeHash, runs: p.runs, arena: p.arena, claims: p.claims)
        return StatsCodeStatus(registered: s.registered, ranked: s.ranked, claim: Self.state(s.claim.state), hit: s.hit.map { hit($0, p) })
    }

    private static func state(_ s: ClaimState) -> StatsClaimState {
        switch s {
        case .claimed: .claimed
        case .claimedTwice: .claimedTwice
        default: .unclaimed
        }
    }

    private func hit(_ h: LookupHit, _ p: Parsed) -> StatsHit {
        let claim = h.codeHash.map { Claims.shared.status(codeHash: $0, claims: p.claims) }
        let marks = claim?.claims.map { StatsClaimMark(hostCode: $0.hostCode, claimedAtMs: $0.claimedAtMs) } ?? []
        let state = claim.map { Self.state($0.state) } ?? .unclaimed
        if let r = h.run, let row = h.row {
            return StatsHit(kind: .run, recordID: r.runId, codeHash: h.codeHash, playedAtMs: r.endedAtMs, eventName: r.eventName,
                            tableLabel: r.tableLabel, hostCode: r.hostCode,
                            team: r.players.map { p.names[$0.heroId] ?? $0.characterName }, difficulty: r.difficulty, outcome: r.outcome.wire,
                            characterName: p.names[row.heroId] ?? row.characterName, classID: row.classId, portraitID: Int(row.portraitId),
                            score: Int(r.score), damage: Int(row.damage), healing: Int(row.healing), saves: Int(row.saves), hpLeft: 0,
                            opponentName: "", hasBots: r.hasBots, claim: state, claims: marks)
        }
        let a = h.arena!
        let outcome = a.outcome == .win ? "win" : (a.outcome == .lose ? "lose" : "draw")
        return StatsHit(kind: .arena, recordID: a.matchId, codeHash: h.codeHash, playedAtMs: a.playedAtMs, eventName: a.eventName,
                        tableLabel: "", hostCode: "", team: [a.me.characterName, a.opponent.characterName], difficulty: "",
                        outcome: outcome, characterName: p.names[a.me.heroId] ?? a.me.characterName, classID: a.me.classId,
                        portraitID: Int(a.me.portraitId), score: 0, damage: Int(a.damageDealt), healing: 0, saves: 0, hpLeft: Int(a.hpLeft),
                        opponentName: p.names[a.opponent.heroId] ?? a.opponent.characterName, hasBots: a.hasBots, claim: state, claims: marks)
    }
}
