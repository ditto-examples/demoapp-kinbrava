import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidPlayerApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var client = TableClient()
    @State private var arena = ArenaClient()
    @State private var tournament = TournamentClient()
    @State private var roster = CharacterRoster()
    /// The launch work (Ditto, the clients, the launch switches) runs once per process.
    @State private var launch = LaunchOnce()

    var body: some Scene {
        #if os(macOS)
        // One window on the Mac, as on the host: a second window would open a second Ditto on the locked store and
        // repeat the launch switches. A single `Window` has no New Window, is the only window a restore brings back, and
        // is always shown at launch (hardware run 2: the player once started with no window at all).
        Window("Kinbrava Mesh", id: "main") { content }
            .defaultLaunchBehavior(.presented)
        #else
        WindowGroup { content }
        #endif
    }

    /// The player's one view, with its launch work (run once per process: `launch`).
    private var content: some View {
        PlayerView(client: client, arena: arena, tournament: tournament, roster: roster, status: dittoBootstrap.status, bootstrap: dittoBootstrap)
            .launchSplash() // Kinbrava Mesh / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
            .pixelText() // Pixelify Sans without its "fi"/"fl" ligatures, which read as an "A" (PixelFont)
            #if os(macOS)
            // Below this the one-column battle can't fit the hand (the window is resizable).
            .frame(minWidth: 360, minHeight: 640)
            #endif
            .task {
                // Once per process, however many windows appear (LaunchOnce).
                guard launch.claim() else { return }
                // Game sound: the saved SOUND settings (and RR_SOUND / RR_MUSIC / RR_SFX) first, then the player.
                // RR_SOUND_LOG=1 logs every command (os_log category "sound").
                SoundPlayer.shared.log = ProcessInfo.processInfo.environment["RR_SOUND_LOG"] == "1"
                SoundPlayer.shared.apply(client.settings.effective.sound)
                SoundPlayer.shared.start()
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
                // With RR_TOURNEY it is the tournament match's auto-cast instead (TourneyMatchClient), never Raid bot mode.
                if ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1", ProcessInfo.processInfo.environment["RR_ARENA"] == nil,
                   ProcessInfo.processInfo.environment["RR_TOURNEY"] == nil {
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
                // PvP Tournament registration (TOURNAMENT on the Main screen); RR_TOURNEY=register for test runs.
                // Phase 4: this phone's match (the Arena's duel screen and rules; RR_AUTOPLAY=1 casts with the shared ArenaBot).
                tournament.matchClient.catalog = catalog
                tournament.matchClient.provider = SharedArenaRules()
                tournament.matchClient.codeHash = { client.claimCodeHash() }
                // Decision 12 (phase 5): the countdown's HP before the first State uses the tournament's numbers, as the
                // host's ArenaRoom and Android (`Balance.forTournament()`; the Arena's while its overrides are empty).
                let tournamentBalance = Balance.companion.default_.forTournament()
                tournament.matchClient.fullHp = { Int(ArenaRules.shared.arenaHp(balance: tournamentBalance, classId: $0)) }
                // Phase 7 (2v2): the room's 2v2 numbers for costs, full HP and auto-play, never the raw file
                // (`Balance.forTwoVTwo()`, as the host's ArenaRoom applies them), and the shared tap / bot targets.
                let twoVTwoBalance = Balance.companion.default_.forTwoVTwo()
                tournament.matchClient.twoVTwoCatalog = RaidCatalog.shared(twoVTwoBalance)
                tournament.matchClient.twoVTwoFullHp = { Int(ArenaRules.shared.arenaHp(balance: twoVTwoBalance, classId: $0)) }
                tournament.matchClient.core.targets = SharedTourneyTargets(twoVTwoBalance)
                tournament.matchClient.makeTeamPick = {
                    let bot = ArenaBot(balance: twoVTwoBalance, staleAfter: ArenaBot.companion.STALE_AFTER_CASTS)
                    return { heroes, slot in
                        bot.pickForPhone(heroes: SharedTourneyTargets.phoneHeroes(heroes), slot: Int32(clamping: slot)).map { Int($0.int32Value) }
                    }
                }
                tournament.attach(bootstrap: dittoBootstrap, rules: SharedTourneyPhoneRules(), playerID: client.playerIDData)
                tournament.applyLaunchSwitch(hero: roster.selected)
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
                         revive: c.revive, healCatch: c.healCatch,
                         // The effects' self-card pick (DuelFxInput.selfCast, Kotlin DuelFxInput.selfCast).
                         shields: c.blockMs > 0 || c.dodgeMs > 0 || c.guardMs > 0 || c.tauntMs > 0,
                         selfHealPct: Int(c.selfHealPct + c.soloHealPct + c.partyHealPct), siphon: c.siphon)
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

/// RRNet's `TourneyPhoneRules` over the shared Kotlin registration rule (shared/…/tournament: `TourneyDocs`,
/// `Registration`), with this build's balance version and `StreamHub.protocolVersion`. Only translation lives here: the
/// synced JSON is parsed once per change (`TourneyData.version`), and a document the shared reader rejects is skipped
/// and logged once (`tourney: skipped <collection> <_id>`, as the host's `SharedTourneyHostRules` and the Kotlin
/// `TournamentSync` on Android).
final class SharedTourneyPhoneRules: TourneyPhoneRules {
    /// One parse of a `TourneyData`, immutable once built.
    private final class Parsed: @unchecked Sendable {
        let version: Int
        let tournaments: [TourneyDoc]
        let entries: [TourneyEntryDoc]
        init(version: Int, tournaments: [TourneyDoc], entries: [TourneyEntryDoc]) {
            self.version = version; self.tournaments = tournaments; self.entries = entries
        }
    }
    private let balance = Balance.companion.default_
    private let lock = NSLock()
    private var cache: Parsed?
    /// The parse before `cache` (phase 6: the correction line compares the last look with this one).
    private var previous: Parsed?
    /// "<collection> <_id>" of every document already logged as skipped.
    private var skipped = Set<String>()
    private let myProtocol = Int32(StreamHub.protocolVersion)

    var rulesVersion: Int { Int(balance.version) }

    func lobby(_ data: TourneyData, myPlayerID: String, inPresence: Set<String>, nowMs: Int64) -> [TourneyLobbyItem] {
        let p = parse(data)
        return Registration.shared.lobby(tournaments: p.tournaments, entries: p.entries, myPlayerId: myPlayerID,
                                         myRules: balance.version, myProtocol: myProtocol, inPresence: inPresence, nowMs: nowMs)
            .map { i in
                TourneyLobbyItem(id: i.tournamentId, format: i.format == .twoVTwo ? .twoVTwo : .oneVOne, title: i.title,
                                 place: i.place, line: i.line, joinable: i.joinable, mine: i.mine,
                                 stage: Tourney.Status(rawValue: i.stage.wire) ?? .registration)
            }
    }

    func status(_ data: TourneyData, tournamentID: String, myPlayerID: String, hasHero: Bool) -> TourneyPhoneStatus? {
        let p = parse(data)
        guard let v = view(p, tournamentID) else { return nil }
        let s = Registration.shared.withHero(
            s: Registration.shared.status(v: v, entries: p.entries, myPlayerId: myPlayerID, myRules: balance.version,
                                          myProtocol: myProtocol),
            hasHero: hasHero)
        return TourneyPhoneStatus(state: Self.state(s.state), teamState: Self.team(s.teamState), line: s.line, teamLine: s.teamLine,
                                  teamCode: s.teamCode, canRegister: s.canRegister, canWithdraw: s.canWithdraw, canLeaveTeam: s.canLeaveTeam,
                                  canPickTeam: s.canPickTeam, canPlaySolo: s.canPlaySolo, canCreateTeam: s.canCreateTeam)
    }

    func joinCheck(_ data: TourneyData, tournamentID: String, typed: String, myPlayerID: String) -> (TourneyJoinCheck, String?) {
        guard let v = view(parse(data), tournamentID) else { return (.noSuchTeam, Registration.shared.joinLine(c: .noSuchTeam)) }
        let c = Registration.shared.joinCheck(v: v, typed: typed, myPlayerId: myPlayerID)
        let check: TourneyJoinCheck = switch c {
        case .ok: .ok
        case .badCode: .badCode
        case .noSuchTeam: .noSuchTeam
        case .teamFull: .teamFull
        default: .ownTeam
        }
        return (check, Registration.shared.joinLine(c: c))
    }

    func newTeamCode(_ data: TourneyData, tournamentID: String, seed: Int64) -> String {
        let p = parse(data)
        guard let v = view(p, tournamentID) else { return "" }
        return Registration.shared.doNewTeamCode(v: v, entries: p.entries, seed: seed)
    }

    func nextEntry(_ data: TourneyData, previous: Tourney.EntryDoc?, tournamentID: String, myPlayerID: String, hero: TourneyHero,
                   teamCode: String?, withdrawn: Bool, createsTeam: Bool, nowMs: Int64) -> Tourney.EntryDoc {
        let e = Registration.shared.nextEntry(
            previous: previous.map(Self.shared), tournamentId: tournamentID, playerId: myPlayerID,
            hero: EntryHero(heroId: hero.heroID, name: hero.name, heroClass: hero.classID, portraitId: Int32(clamping: hero.portraitID),
                            peerKey: hero.peerKey, deviceCode: hero.deviceCode),
            teamCode: teamCode, withdrawn: withdrawn, rules: balance.version, protocol: myProtocol, nowMs: nowMs,
            view: view(parse(data), tournamentID), createsTeam: createsTeam)
        return Self.doc(e)
    }

    func myEntry(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> Tourney.EntryDoc? {
        entry(parse(data), tournamentID, myPlayerID).map(Self.doc)
    }

    func typedCode(_ raw: String) -> String { Registration.shared.typedCode(raw: raw) }

    let phoneText: TourneyPhoneText = {
        let x = Registration.shared.phoneText
        return TourneyPhoneText(heading: x.heading, empty: x.empty, register: x.registerTitle, withdraw: x.withdrawTitle, noHero: x.noHero,
                                writeFailed: x.writeFailed, createTeam: x.createTeamTitle, joinTeam: x.joinTeamTitle,
                                playSolo: x.playSoloTitle, leaveTeam: x.leaveTeamTitle, codeLabel: x.codeLabel,
                                codeAccessibility: x.codeAccessibility, giveCode: x.giveCode, ladder: x.ladder, yourPath: x.yourPath,
                                allMatches: x.allMatches, upNext: x.upNext, against: x.against, won: x.won,
                                youreUp: x.youreUp, connecting: x.connecting, readyWait: x.readyWait, startingIn: x.startingIn,
                                youWon: x.youWon, youLost: x.youLost, replayed: x.replayed,
                                watch: x.watch, stopWatching: x.stopWatching, watchFull: x.watchFull, watchWaiting: x.watchWaiting,
                                watchingRow: x.watchingRow, watchWins: x.watchWins, aCard: x.aCard,
                                stopWatchingLabel: x.stopWatchingLabel,
                                youWonForfeit: x.youWonForfeit, youLostForfeit: x.youLostForfeit,
                                winsByForfeit: Watch.shared.text.winsByForfeit,
                                teamWins: x.teamWins, teamWinsByForfeit: Watch.shared.text.teamWinsByForfeit,
                                castOn: TeamDuel.shared.text.castOn, guardedChip: TeamDuel.shared.text.guarded)
    }()

    func ladder(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> TourneyPhoneLadder? {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let l = Ladder.shared.phone(t: t, myPlayerId: myPlayerID, text: Registration.shared.phoneText) else { return nil }
        func match(_ m: LadderMatch) -> TourneyLadderMatch {
            TourneyLadderMatch(id: m.id, a: m.a, b: m.b, winner: m.winner.map { $0 == .a ? .a : .b }, next: m.next, mine: m.mine, live: m.live, tag: m.tag,
                               line: m.line, sideA: m.sideA, sideB: m.sideB)
        }
        let state: TourneyLadderState = switch l.state {
        case .in: .inBracket
        case .out: .out
        case .champion: .champion
        case .over: .over
        default: .notIn
        }
        return TourneyPhoneLadder(
            state: state, line: l.line, partnerLine: l.partnerLine, nextLine: l.nextLine, championLine: l.championLine,
            path: l.path.map(match),
            rounds: l.rounds.map { r in TourneyLadderRound(title: r.title, matches: r.matches.map(match)) },
            up: l.up.map { TourneyPhoneUp(matchId: $0.matchId, live: $0.live, line: $0.line) }, nowLine: l.nowLine,
            canWatch: l.canWatch)
    }

    func match(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyPhoneMatch? {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let b = Ladder.shared.bracketOf(t: t), let seats = RRShared.Match.shared.seats(t: b, matchId: matchID) else { return nil }
        let mapped = seats.map {
            TourneyMatchSeat(slot: Int($0.slot), playerId: $0.playerId, name: $0.name, heroClass: $0.heroClass,
                             portraitId: Int($0.portraitId) ?? 0, bot: $0.bot, team: Int($0.team))
        }
        var portraits: [String: Int] = [:]
        for s in mapped { if let e = b.entrants[s.playerId] { portraits[s.playerId] = Int(e.portraitId) } }
        let winner = RRShared.Match.shared.winnerTeam(t: b, matchId: matchID)?.intValue
        // Phase 6: the document's `how` of a done match (a staff FORFEIT shows the forfeit line).
        let forfeit = winner != nil && b.matches.first(where: { $0.id == matchID })?.how == .forfeit
        return TourneyPhoneMatch(hostPeerKey: t.hostPeerKey, seats: mapped, portraits: portraits, winnerTeam: winner, forfeit: forfeit)
    }

    /// Phase 6: `PhoneLadder.correctionLine` between the brackets of two looks (the shared `PhoneText`).
    func correctionLine(before: TourneyData?, now: TourneyData, tournamentID: String, myPlayerID: String) -> String? {
        guard let before, before.version != now.version,
              let t = parse(now).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let b = Ladder.shared.bracketOf(t: t) else { return nil }
        let was = parse(before).tournaments.first(where: { $0.tournamentId == tournamentID }).flatMap { Ladder.shared.bracketOf(t: $0) }
        return PhoneLadder.companion.correctionLine(before: was, now: b, playerId: myPlayerID, text: Registration.shared.phoneText)
    }

    func hostPeerKey(_ data: TourneyData, tournamentID: String) -> String? {
        parse(data).tournaments.first(where: { $0.tournamentId == tournamentID })?.hostPeerKey
    }

    /// As the host's `SharedTourneyHostRules.watchLine` (phase 7: partner cards and guarded hits too).
    func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String {
        SharedWatchLine.line(hit, casterName: casterName, targetName: targetName, cardName: cardName, aimedName: aimedName)
    }

    func teamName(_ names: [String]) -> String { TeamName.shared.of(names: names) }

    func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status? {
        parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }).flatMap { Tourney.Status(rawValue: $0.status.wire) }
    }

    private func view(_ p: Parsed, _ tournamentID: String) -> RegistrationView? {
        p.tournaments.first { $0.tournamentId == tournamentID }.map { Registration.shared.view(t: $0, entries: p.entries) }
    }

    /// This phone's document in the tournament (one per `_id`), any state.
    private func entry(_ p: Parsed, _ tournamentID: String, _ playerID: String) -> TourneyEntryDoc? {
        p.entries.first { $0.tournamentId == tournamentID && $0.playerId == playerID }
    }

    private static func doc(_ e: TourneyEntryDoc) -> Tourney.EntryDoc {
        Tourney.EntryDoc(tournamentId: e.tournamentId, playerId: e.playerId, heroId: e.heroId, name: e.name, heroClass: e.heroClass,
                         portraitId: Int(e.portraitId), peerKey: e.peerKey, deviceCode: e.deviceCode, registeredAtMs: e.registeredAtMs,
                         withdrawn: e.withdrawn, rules: e.rules?.intValue, protocol: e.protocol?.intValue, teamCode: e.teamCode,
                         teamAtMs: e.teamAtMs, bot: e.bot, teamCreator: e.teamCreator)
    }

    private static func shared(_ e: Tourney.EntryDoc) -> TourneyEntryDoc {
        TourneyEntryDoc(tournamentId: e.tournamentId, playerId: e.playerId, heroId: e.heroId, name: e.name, heroClass: e.heroClass,
                        portraitId: Int32(clamping: e.portraitId), peerKey: e.peerKey, deviceCode: e.deviceCode,
                        registeredAtMs: e.registeredAtMs, withdrawn: e.withdrawn, rules: e.rules.map { KotlinInt(int: Int32(clamping: $0)) },
                        protocol: e.protocol.map { KotlinInt(int: Int32(clamping: $0)) }, teamCode: e.teamCode, teamAtMs: e.teamAtMs, bot: e.bot,
                        teamCreator: e.teamCreator)
    }

    /// One case each way (Kotlin `EntryState`, `TeamState`).
    private static func state(_ s: EntryState) -> TourneyEntryState {
        switch s {
        case .registered: .registered
        case .full: .full
        case .removed: .removed
        case .needsUpdate: .needsUpdate
        case .closed: .closed
        default: .notRegistered
        }
    }

    private static func team(_ t: TeamState) -> TourneyTeamState {
        switch t {
        case .team: .team
        case .waitingForPartner: .waitingForPartner
        case .solo: .solo
        case .demoted: .demoted
        case .partnerOnWaitingList: .partnerOnWaitingList
        default: .none
        }
    }

    /// The parse for `data`'s version, made outside the lock.
    private func parse(_ data: TourneyData) -> Parsed {
        if let c = lock.withLock({ cache }), c.version == data.version { return c }
        if let p = lock.withLock({ previous }), p.version == data.version { return p }
        let made = Parsed(
            version: data.version,
            tournaments: read(data.tournaments, collection: Tourney.Collections.tournaments) { TourneyDocs.shared.tournamentFromJson(json: $0) },
            entries: read(data.entries, collection: Tourney.Collections.entries) { TourneyDocs.shared.entryFromJson(json: $0) })
        lock.withLock {
            if (cache?.version ?? -1) < made.version { previous = cache; cache = made } else if previous == nil { previous = made }
        }
        return made
    }

    private func read<T>(_ json: [String], collection: String, _ reader: (String) -> T?) -> [T] {
        json.compactMap { doc in
            if let parsed = reader(doc) { return parsed }
            let id = TourneyDocs.shared.idForLog(json: doc)
            if lock.withLock({ skipped.insert("\(collection) \(id)").inserted }) {
                AppLog.log("tourney: skipped \(collection) \(id)", level: .warning)
            }
            return nil
        }
    }
}

/// Phase 7: one watched hit's or partner card's line from the shared `Watch` (the player's twin of the host's adapter).
enum SharedWatchLine {
    static func line(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String {
        if let a = hit.assist {
            let w = WatchAssist(caster: Int32(clamping: a.caster), target: Int32(clamping: a.target), card: Int32(clamping: a.card),
                                healed: Int32(clamping: a.healed), power: Int32(clamping: a.power), revived: a.revived,
                                shielded: a.shielded, guarded: a.guarded)
            return Watch.shared.assistLine(a: w, casterName: casterName, targetName: targetName, cardName: cardName, text: Watch.shared.text)
        }
        let h = WatchHit(caster: Int32(clamping: hit.caster), target: Int32(clamping: hit.target), card: Int32(clamping: hit.card),
                         damage: Int32(clamping: hit.damage), weakness: hit.weakness, blocked: hit.blocked, reflected: hit.reflected,
                         knockedOut: hit.knockedOut, poison: hit.poison, selfCast: hit.selfCast,
                         aimed: hit.aimed.map { KotlinInt(int: Int32(clamping: $0)) })
        return Watch.shared.hitLine(hit: h, casterName: casterName, targetName: targetName, cardName: cardName, text: Watch.shared.text,
                                    aimedName: aimedName)
    }
}

/// Phase 7: RRFormat's `TourneyTargets` over the shared `ArenaBot` with the 2v2 numbers (`tapAim`, `targetForPhone`).
/// Translation only.
final class SharedTourneyTargets: TourneyTargets {
    private let bot: ArenaBot
    init(_ balance: Balance) { bot = ArenaBot(balance: balance, staleAfter: ArenaBot.companion.STALE_AFTER_CASTS) }

    func cardAim(_ card: Int) -> TourneyCardAim? {
        switch bot.tapAim(cardWireId: Int32(clamping: card)) {
        case .opponent: .opponent
        case .partner: .partner
        case .revive: .revive
        case .me: .me
        case .meOrPartner: .meOrPartner
        default: nil
        }
    }

    func botTarget(heroes: [Int: TourneyHeroSnapshot], slot: Int, card: Int) -> Int? {
        bot.targetForPhone(heroes: Self.phoneHeroes(heroes), slot: Int32(clamping: slot), cardWireId: Int32(clamping: card))
            .map { Int($0.int32Value) }
    }

    /// Slots 0… in order while every one is known (the shared rule wants all four), else what is known in order.
    static func phoneHeroes(_ heroes: [Int: TourneyHeroSnapshot]) -> [PhoneHero] {
        (0..<heroes.count).compactMap { heroes[$0] }.map { h in
            PhoneHero(hp: Int32(clamping: h.hp), maxHp: Int32(clamping: h.maxHp), powerMilli: Int32(clamping: h.powerMilli),
                      hand: h.hand.map { KotlinInt(int: Int32(clamping: $0)) }, weakness: h.weakness, glowing: h.glowing,
                      knockedOut: h.knockedOut, shielded: h.shielded, guarded: h.guarded)
        }
    }
}
