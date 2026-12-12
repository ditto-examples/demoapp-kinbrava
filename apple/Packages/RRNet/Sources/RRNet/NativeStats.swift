import Foundation
import RRRules

public final class SharedStatsRules: StatsRules {
    public init() {}
    private final class Parsed {
        let data: StatsData
        let runs: [Stats.RunRecord]
        let arena: [Stats.ArenaRecord]
        let claims: [Stats.ClaimRecord]
        let payload: [String: Any]
        let names: [String: String]
        init(_ data: StatsData) {
            self.data = data
            func documents<T>(_ docs: [String], _ read: ([String: Any?]) -> T?) -> [T] {
                docs.compactMap { json in
                    guard let obj = RuleValue.parse(json)?.raw as? [String: Any] else { return nil }
                    return read(obj)
                }
            }
            runs = documents(data.runs, Stats.RunRecord.init(document:))
            arena = documents(data.arena, Stats.ArenaRecord.init(document:))
            claims = documents(data.claims, Stats.ClaimRecord.init(document:))
            var fold = [String: String]()
            func remember(_ s: String?) { if let s { fold[s] = s.lowercased() } }
            for r in runs { remember(r.eventName); for p in r.players { remember(p.characterName) } }
            for r in arena { remember(r.eventName); remember(r.me.characterName); remember(r.opponent.characterName) }
            payload = ["runs": runs.map(\.document), "arena": arena.map(\.document), "claims": claims.map(\.document), "fold": fold]
            names = Self.query(payload, "names", [:]).raw as! [String: String]
        }
        static func query(_ base: [String: Any], _ action: String, _ fields: [String: Any]) -> RuleValue {
            var q = base.merging(fields) { _, new in new }
            q["action"] = action
            return nativeResponse(q, call: rr_records_query, free: rr_records_free)
        }
        func call(_ action: String, _ fields: [String: Any] = [:]) -> RuleValue {
            var args = fields
            if let text = fields["event"] as? String ?? fields["query"] as? String {
                var folds = payload["fold"] as! [String: String]
                folds[text] = text.lowercased()
                args["fold"] = folds
            }
            return Self.query(payload, action, args)
        }
    }
    private let lock = NSLock()
    private var cache: Parsed?
    private func parse(_ data: StatsData) -> Parsed {
        if let p = lock.withLock({ cache }), p.data == data { return p }
        let p = Parsed(data)
        lock.withLock { if (cache?.data.version ?? -1) <= data.version { cache = p } }
        return p
    }
    public func prepare(_ data: StatsData) { _ = parse(data) }
    public func botOnly(_ data: StatsData) -> Stats.RemovalSet {
        let found = parse(data).call("botOnly")
        return Stats.RemovalSet(runs: found.runIds.list.map { .init(hostCode: $0.hostCode.text, runId: $0.runId.text) },
            arenaResults: found.arenaIds.list.map { .init(matchId: $0.matchId.text, heroId: $0.heroId.text) })
    }
    public func botOnlyLines(_ ids: Stats.RemovalSet, _ data: StatsData) -> [String] {
        let p = parse(data)
        var lines: [String] = []
        for id in ids.runs {
            guard let r = p.runs.first(where: { $0.hostCode == id.hostCode && $0.runId == id.runId }) else { continue }
            lines.append(BotRecordsText.raidLine(hostCode: r.hostCode, runId: r.runId, startedAtMs: r.startedAtMs, eventName: r.eventName,
                tableLabel: r.tableLabel, difficulty: r.difficulty, players: r.players.map { ($0.characterName, $0.isBot) }))
        }
        var seen = Set<String>()
        for id in ids.arenaResults where seen.insert(id.matchId).inserted {
            let rows = p.arena.filter { $0.matchId == id.matchId }
            if let first = rows.first {
                lines.append(BotRecordsText.arenaLine(matchId: id.matchId, heroNames: rows.map { $0.me.characterName },
                    playedAtMs: first.playedAtMs, eventName: first.eventName))
            }
        }
        return lines
    }
    public func boards(_ data: StatsData, event: String?) -> StatsBoards {
        let v = parse(data).call("rank", ["event": event ?? ""])
        func player(_ p: RuleValue) -> StatsPlayerRow {
            StatsPlayerRow(rank: p.rank.int, heroKey: p.heroId.text + "@" + p.deviceCode.text, name: p.name.text, classID: p.classId.text,
                portraitID: p.portraitId.int, value: p.value.int, playedAtMs: p.playedAtMs.long, tableLabel: p.tableLabel.text, difficulty: p.difficulty.text)
        }
        return StatsBoards(teams: v.teams.list.map { b in
            StatsDifficultyBoard(difficulty: b.difficulty.text, teams: b.teams.list.map { t in
                StatsTeamRow(rank: t.rank.int, names: t.names.strings, score: t.score.int, playedAtMs: t.playedAtMs.long,
                    tableLabel: t.tableLabel.text, runID: t.hostCode.text + "/" + t.runId.text)
            })
        }, damage: v.damage.list.map(player), healing: v.healing.list.map(player), arena: v.arena.list.map { a in
            StatsArenaRow(rank: a.rank.int, heroKey: a.heroId.text + "@" + a.deviceCode.text, name: a.name.text, classID: a.classId.text,
                portraitID: a.portraitId.int, wins: a.wins.int, matches: a.matches.int, winPercent: a.winPercent.int, lastPlayedAtMs: a.lastPlayedAtMs.long)
        })
    }
    private static func state(_ value: String?) -> StatsClaimState {
        switch value { case "CLAIMED": .claimed; case "CLAIMED_TWICE": .claimedTwice; default: .unclaimed }
    }
    public func lookup(codeHash: String, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return p.call("lookup", ["method": "code", "lookupHash": codeHash]).list.map { hit($0, p) }
    }
    public func search(name: String, fromMs: Int64, toMs: Int64, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return p.call("lookup", ["method": "name", "query": name, "from": fromMs, "now": toMs]).list.map { hit($0, p) }
    }
    public func codeStatus(recordID: String, codeHash: String?, _ data: StatsData) -> StatsCodeStatus {
        let p = parse(data)
        let s = p.call("codeStatus", ["method": "code", "lookupHash": codeHash ?? "", "record": recordID])
        return StatsCodeStatus(registered: s.registered.flag, ranked: s.ranked.flag, claim: Self.state(s.claim.state.string),
                               hit: s.hit.optional.map { hit($0, p) })
    }
    private func hit(_ h: RuleValue, _ p: Parsed) -> StatsHit {
        let mark = h.hash.string.map { p.call("status", ["hash": $0]) }
        let marks: [StatsClaimMark] = mark?.indices.list.map { index in
            let c = p.claims[index.int]
            return StatsClaimMark(hostCode: c.hostCode, claimedAtMs: c.claimedAtMs)
        } ?? []
        let state = Self.state(mark?.state.string)
        if h.kind.text == "RUN" {
            let r = p.runs[h.index.int], row = r.players[h.row.int]
            return StatsHit(kind: .run, recordID: r.runId, codeHash: h.hash.string, playedAtMs: r.endedAtMs, eventName: r.eventName,
                tableLabel: r.tableLabel, hostCode: r.hostCode, team: r.players.map { p.names[$0.heroId] ?? $0.characterName },
                difficulty: r.difficulty, outcome: r.outcome.rawValue, characterName: p.names[row.heroId] ?? row.characterName,
                classID: row.classId, portraitID: row.portraitId, score: r.score, damage: row.damage, healing: row.healing, saves: row.saves,
                hpLeft: 0, opponentName: "", hasBots: r.hasBots, claim: state, claims: marks)
        }
        let a = p.arena[h.index.int]
        return StatsHit(kind: .arena, recordID: a.matchId, codeHash: h.hash.string, playedAtMs: a.playedAtMs, eventName: a.eventName,
            tableLabel: "", hostCode: "", team: [a.me.characterName, a.opponent.characterName], difficulty: "", outcome: a.outcome.rawValue,
            characterName: p.names[a.me.heroId] ?? a.me.characterName, classID: a.me.classId, portraitID: a.me.portraitId, score: 0,
            damage: a.damageDealt, healing: 0, saves: 0, hpLeft: a.hpLeft, opponentName: p.names[a.opponent.heroId] ?? a.opponent.characterName,
            hasBots: a.hasBots, claim: state, claims: marks)
    }
}
