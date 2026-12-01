import Foundation

// Event stats records (runs, Arena results, claims) as plain data and their Ditto document shapes, namespaced
// under `Stats` (`Stats.RunRecord`, …) so app files that also import RRShared, whose Kotlin twins have the plain
// names, need no module qualifiers.
// The Kotlin twin is shared/…/stats (`Records.kt`, `RecordDocs.kt`); both are tested against the same JSON
// vectors (`RecordDocsTest.kt`, `StatsRecordsTests.swift`). Change both together. RRNet can't link RRShared,
// so the hosts and phones write these documents from here; the rankings stay in Kotlin (`Leaderboard`), reached
// through the apps' RRShared adapters.
//
// Shapes (data-modeling skill: one document per run / match / claim, scope in a composite `_id`, keyed maps
// for per-entity entries, no shared counters):
// - `runs`: `_id {hostCode, runId}`; `players` is a map keyed by hero id, each row with its `seat`.
// - `arenaResults`: `_id {matchId, heroId}` (the writer's hero); `opponent` is an object.
// - `claims`: `_id {codeHash, hostCode}`: two hosts claiming offline make two documents.
// Every document has `v` = 1; times are epoch ms; a field with no value is left out, never null. Write `runs` and
// `arenaResults` with ON ID CONFLICT DO UPDATE (single writer), `claims` with ON ID CONFLICT DO NOTHING (a second
// MARK CLAIMED must not move the first mark). Readers derive `team` and `hasBots` from `players`. Every seat needs
// a unique, non-empty hero id (bots too): `players` is keyed by it.

/// An Arena match's outcome from one phone's side.
public enum ArenaOutcome: String, Sendable, Codable { case win, lose, draw }

/// Namespace for the Swift twins of shared/…/stats: `Stats.ClaimCode`, `Stats.RunRecord`, `Stats.ArenaRecord`, …
/// (the Kotlin types in RRShared keep the plain names).
public enum Stats {}

extension Stats {
    /// How a run ended. `ended`: the host pressed End raid (or the table broke up) before a win or a loss.
    public enum RunOutcome: String, Sendable, Codable { case won, lost, ended }

    /// Which kind of record a claim code belongs to.
    public enum RecordKind: String, Sendable, Codable { case run, arena }

    public enum Collections {
        public static let runs = "runs"
        public static let arenaResults = "arenaResults"
        public static let claims = "claims"
        public static let version = 1
    }

    /// One seat in a run: the hero, the run totals, and the player's claim-code hash (nil for bots).
    public struct RunPlayerRow: Equatable, Sendable, Codable {
        public var heroId: String
        public var deviceCode: String
        public var characterName: String
        public var classId: String
        public var portraitId: Int
        public var isBot: Bool
        public var damage: Int
        public var healing: Int
        public var saves: Int
        public var codeHash: String?

        public init(heroId: String, deviceCode: String, characterName: String, classId: String, portraitId: Int,
                    isBot: Bool, damage: Int, healing: Int, saves: Int, codeHash: String?) {
            self.heroId = heroId; self.deviceCode = deviceCode; self.characterName = characterName; self.classId = classId
            self.portraitId = portraitId; self.isBot = isBot; self.damage = damage; self.healing = healing; self.saves = saves
            self.codeHash = codeHash
        }
    }

    /// One run at one table, written by the host when the run ends. `players` keep seat order.
    public struct RunRecord: Equatable, Sendable, Codable {
        public var runId: String
        public var startedAtMs: Int64
        public var endedAtMs: Int64
        public var hostCode: String
        public var tableLabel: String
        /// The host's event label, or nil for no event.
        public var eventName: String?
        /// "easy", "normal" or "hard", or a hidden run's id ("ditto_office").
        public var difficulty: String
        public var outcome: RunOutcome
        public var score: Int
        public var roomsCleared: Int
        /// Any bot seat: saved, never ranked.
        public var hasBots: Bool
        /// Sorted hero ids of every seat: the team's identity.
        public var team: [String]
        public var players: [RunPlayerRow]

        /// A record with `team` and `hasBots` worked out from `players` (Kotlin `RunRecord.create`).
        public init(runId: String, startedAtMs: Int64, endedAtMs: Int64, hostCode: String, tableLabel: String,
                    eventName: String?, difficulty: String, outcome: RunOutcome, score: Int, roomsCleared: Int,
                    players: [RunPlayerRow]) {
            self.init(runId: runId, startedAtMs: startedAtMs, endedAtMs: endedAtMs, hostCode: hostCode, tableLabel: tableLabel,
                      eventName: eventName, difficulty: difficulty, outcome: outcome, score: score, roomsCleared: roomsCleared,
                      hasBots: players.contains { $0.isBot }, team: Self.teamKey(players.map(\.heroId)), players: players)
        }

        public init(runId: String, startedAtMs: Int64, endedAtMs: Int64, hostCode: String, tableLabel: String,
                    eventName: String?, difficulty: String, outcome: RunOutcome, score: Int, roomsCleared: Int,
                    hasBots: Bool, team: [String], players: [RunPlayerRow]) {
            self.runId = runId; self.startedAtMs = startedAtMs; self.endedAtMs = endedAtMs; self.hostCode = hostCode
            self.tableLabel = tableLabel; self.eventName = eventName; self.difficulty = difficulty; self.outcome = outcome
            self.score = score; self.roomsCleared = roomsCleared; self.hasBots = hasBots; self.team = team; self.players = players
        }

        /// A team's identity: its hero ids, sorted, without repeats.
        public static func teamKey(_ heroIds: [String]) -> [String] { Array(Set(heroIds)).sorted() }

        public var document: [String: Any] {
            var players: [String: Any] = [:]
            for (seat, p) in self.players.enumerated() {
                var row: [String: Any] = [
                    "seat": seat, "deviceCode": p.deviceCode, "characterName": p.characterName, "classId": p.classId,
                    "portraitId": p.portraitId, "isBot": p.isBot, "damage": p.damage, "healing": p.healing, "saves": p.saves,
                ]
                row["codeHash"] = p.codeHash
                players[p.heroId] = row
            }
            var doc: [String: Any] = [
                "_id": ["hostCode": hostCode, "runId": runId], "v": Collections.version,
                "startedAtMs": startedAtMs, "endedAtMs": endedAtMs, "tableLabel": tableLabel, "difficulty": difficulty,
                "outcome": outcome.rawValue, "score": score, "roomsCleared": roomsCleared, "hasBots": hasBots,
                "team": team, "players": players,
            ]
            doc["eventName"] = eventName
            return doc
        }

        /// The document as it is written to Ditto: `document` with every optional field present, as null when it has no
        /// value (`eventName`, each row's `codeHash`). A write with `ON ID CONFLICT DO UPDATE` merges objects key by key and
        /// keeps keys the new document leaves out (data-modeling skill: "a MAP overwrite keeps omitted keys"), so leaving a
        /// field out could keep an older write's value. Readers treat null as no value.
        public var writeDocument: [String: Any?] {
            var doc: [String: Any?] = document.mapValues { $0 }
            doc["eventName"] = .some(eventName)
            var players: [String: Any?] = [:]
            for (heroId, row) in (document["players"] as? [String: Any]) ?? [:] {
                var r: [String: Any?] = ((row as? [String: Any]) ?? [:]).mapValues { $0 }
                r["codeHash"] = .some(self.players.first { $0.heroId == heroId }?.codeHash)
                players[heroId] = r
            }
            doc["players"] = players
            return doc
        }

        /// Reads a `runs` document (Ditto `item.value`, or parsed `jsonData()`); nil if it isn't a valid record.
        public init?(document d: [String: Any?]) {
            guard let id = Doc.object(d["_id"]), let runId = Doc.string(id["runId"]), let hostCode = Doc.string(id["hostCode"]),
                  let startedAtMs = Doc.int64(d["startedAtMs"]), let endedAtMs = Doc.int64(d["endedAtMs"]),
                  let tableLabel = Doc.string(d["tableLabel"]), let difficulty = Doc.string(d["difficulty"]),
                  let outcome = Doc.string(d["outcome"]).flatMap(RunOutcome.init(rawValue:)),
                  let score = Doc.int(d["score"]), let roomsCleared = Doc.int(d["roomsCleared"]),
                  let playersAny = Doc.object(d["players"]) else { return nil }
            var rows: [(Int, RunPlayerRow)] = []
            for (heroId, value) in playersAny {
                guard let p = Doc.object(value), let seat = Doc.int(p["seat"]), let deviceCode = Doc.string(p["deviceCode"]),
                      let name = Doc.string(p["characterName"]), let classId = Doc.string(p["classId"]),
                      let portraitId = Doc.int(p["portraitId"]), let isBot = Doc.bool(p["isBot"]), let damage = Doc.int(p["damage"]),
                      let healing = Doc.int(p["healing"]), let saves = Doc.int(p["saves"]) else { return nil }
                rows.append((seat, RunPlayerRow(heroId: heroId, deviceCode: deviceCode, characterName: name, classId: classId,
                                                portraitId: portraitId, isBot: isBot, damage: damage, healing: healing, saves: saves,
                                                codeHash: Doc.string(p["codeHash"]))))
            }
            // team and hasBots are worked out from the seats, never trusted from the document (a synced document whose
            // stored team disagrees with its players must not mislabel a board). A stored hasBots = true still counts.
            self.init(runId: runId, startedAtMs: startedAtMs, endedAtMs: endedAtMs, hostCode: hostCode, tableLabel: tableLabel,
                      eventName: Doc.string(d["eventName"]), difficulty: difficulty, outcome: outcome, score: score,
                      roomsCleared: roomsCleared, players: rows.sorted { $0.0 < $1.0 }.map(\.1))
            if Doc.bool(d["hasBots"]) == true { hasBots = true }
        }

        public init?(json: String) {
            guard let d = Doc.parse(json) else { return nil }
            self.init(document: d)
        }
    }

    /// One side of an Arena match.
    public struct ArenaSide: Equatable, Sendable, Codable {
        public var heroId: String
        public var deviceCode: String
        public var characterName: String
        public var classId: String
        public var portraitId: Int

        public init(heroId: String, deviceCode: String, characterName: String, classId: String, portraitId: Int) {
            self.heroId = heroId; self.deviceCode = deviceCode; self.characterName = characterName; self.classId = classId
            self.portraitId = portraitId
        }
    }

    /// One phone's record of an Arena match (`me` is the writer). Both phones write one, sharing `matchId`.
    public struct ArenaRecord: Equatable, Sendable, Codable {
        public var matchId: String
        public var playedAtMs: Int64
        public var eventName: String?
        public var me: ArenaSide
        public var opponent: ArenaSide
        /// From `me`'s side.
        public var outcome: ArenaOutcome
        public var hpLeft: Int
        public var damageDealt: Int
        /// Either side was a bot: saved, never ranked.
        public var hasBots: Bool
        /// `me`'s claim-code hash (nil for a bot).
        public var codeHash: String?
        /// `me` played by itself (autoplay): true for a bot's record, false for a human's, nil from a build that did not
        /// know the field (older builds; readers then fall back to "bots and no code").
        public var selfBot: Bool?

        public init(matchId: String, playedAtMs: Int64, eventName: String?, me: ArenaSide, opponent: ArenaSide,
                    outcome: ArenaOutcome, hpLeft: Int, damageDealt: Int, hasBots: Bool, codeHash: String?, selfBot: Bool? = nil) {
            self.selfBot = selfBot
            self.matchId = matchId; self.playedAtMs = playedAtMs; self.eventName = eventName; self.me = me
            self.opponent = opponent; self.outcome = outcome; self.hpLeft = hpLeft; self.damageDealt = damageDealt
            self.hasBots = hasBots; self.codeHash = codeHash
        }

        public var document: [String: Any] {
            var doc: [String: Any] = [
                "_id": ["matchId": matchId, "heroId": me.heroId], "v": Collections.version, "playedAtMs": playedAtMs,
                "deviceCode": me.deviceCode, "characterName": me.characterName, "classId": me.classId, "portraitId": me.portraitId,
                "opponent": [
                    "heroId": opponent.heroId, "deviceCode": opponent.deviceCode, "characterName": opponent.characterName,
                    "classId": opponent.classId, "portraitId": opponent.portraitId,
                ] as [String: Any],
                "outcome": outcome.rawValue, "hpLeft": hpLeft, "damageDealt": damageDealt, "hasBots": hasBots,
            ]
            doc["eventName"] = eventName
            doc["codeHash"] = codeHash
            if let selfBot { doc["selfBot"] = selfBot }
            return doc
        }

        /// The document as it is written to Ditto: `document` with `eventName` and `codeHash` always present (null when
        /// none), so a re-sent write never keeps an older value (see `RunRecord.writeDocument`).
        public var writeDocument: [String: Any?] {
            var doc: [String: Any?] = document.mapValues { $0 }
            doc["eventName"] = .some(eventName)
            doc["codeHash"] = .some(codeHash)
            doc["selfBot"] = .some(selfBot)
            return doc
        }

        public init?(document d: [String: Any?]) {
            guard let id = Doc.object(d["_id"]), let matchId = Doc.string(id["matchId"]), let heroId = Doc.string(id["heroId"]),
                  let playedAtMs = Doc.int64(d["playedAtMs"]), let me = Self.side(d, heroId: heroId),
                  let opponentDoc = Doc.object(d["opponent"]), let opponent = Self.side(opponentDoc, heroId: nil),
                  let outcome = Doc.string(d["outcome"]).flatMap(ArenaOutcome.init(rawValue:)),
                  let hpLeft = Doc.int(d["hpLeft"]), let damageDealt = Doc.int(d["damageDealt"]),
                  let hasBots = Doc.bool(d["hasBots"]) else { return nil }
            self.init(matchId: matchId, playedAtMs: playedAtMs, eventName: Doc.string(d["eventName"]), me: me, opponent: opponent,
                      outcome: outcome, hpLeft: hpLeft, damageDealt: damageDealt, hasBots: hasBots, codeHash: Doc.string(d["codeHash"]),
                      selfBot: Doc.bool(d["selfBot"]))
        }

        public init?(json: String) {
            guard let d = Doc.parse(json) else { return nil }
            self.init(document: d)
        }

        private static func side(_ d: [String: Any?], heroId: String?) -> ArenaSide? {
            guard let heroId = heroId ?? Doc.string(d["heroId"]), let deviceCode = Doc.string(d["deviceCode"]),
                  let name = Doc.string(d["characterName"]), let classId = Doc.string(d["classId"]),
                  let portraitId = Doc.int(d["portraitId"]) else { return nil }
            return ArenaSide(heroId: heroId, deviceCode: deviceCode, characterName: name, classId: classId, portraitId: portraitId)
        }
    }

    /// A host marked a code claimed. One document per (code hash, host).
    public struct ClaimRecord: Equatable, Sendable, Codable {
        public var codeHash: String
        public var kind: RecordKind
        /// The run's `runId` or the match's `matchId`.
        public var recordId: String
        /// The claiming host's device code.
        public var hostCode: String
        public var claimedAtMs: Int64

        public init(codeHash: String, kind: RecordKind, recordId: String, hostCode: String, claimedAtMs: Int64) {
            self.codeHash = codeHash; self.kind = kind; self.recordId = recordId; self.hostCode = hostCode
            self.claimedAtMs = claimedAtMs
        }

        public var document: [String: Any] {
            ["_id": ["codeHash": codeHash, "hostCode": hostCode], "v": Collections.version, "kind": kind.rawValue,
             "recordId": recordId, "claimedAtMs": claimedAtMs]
        }

        public init?(document d: [String: Any?]) {
            guard let id = Doc.object(d["_id"]), let codeHash = Doc.string(id["codeHash"]), let hostCode = Doc.string(id["hostCode"]),
                  let kind = Doc.string(d["kind"]).flatMap(RecordKind.init(rawValue:)), let recordId = Doc.string(d["recordId"]),
                  let claimedAtMs = Doc.int64(d["claimedAtMs"]) else { return nil }
            self.init(codeHash: codeHash, kind: kind, recordId: recordId, hostCode: hostCode, claimedAtMs: claimedAtMs)
        }

        public init?(json: String) {
            guard let d = Doc.parse(json) else { return nil }
            self.init(document: d)
        }
    }
}

/// Lenient readers for document values (Ditto hands back Int, Int64, Double or NSNumber; JSON gives NSNumber).
enum Doc {
    static func parse(_ json: String) -> [String: Any?]? {
        guard let obj = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any] else { return nil }
        return obj.mapValues { $0 }
    }

    static func unwrap(_ v: Any??) -> Any? {
        guard let v = v ?? nil, !(v is NSNull) else { return nil }
        return v
    }

    static func object(_ v: Any??) -> [String: Any?]? {
        if let d = unwrap(v) as? [String: Any?] { return d }
        if let d = unwrap(v) as? [String: Any] { return d.mapValues { $0 } }
        return nil
    }

    static func array(_ v: Any??) -> [Any?]? {
        if let a = unwrap(v) as? [Any?] { return a }
        if let a = unwrap(v) as? [Any] { return a.map { $0 } }
        return nil
    }

    static func string(_ v: Any??) -> String? { unwrap(v) as? String }

    /// Only a real Bool (Swift Bool or CFBoolean); a 0/1 number is not one, matching the Kotlin reader.
    static func bool(_ v: Any??) -> Bool? {
        guard let x = unwrap(v) else { return nil }
        if let n = x as? NSNumber, type(of: x) != Bool.self {
            return CFGetTypeID(n) == CFBooleanGetTypeID() ? n.boolValue : nil
        }
        return x as? Bool
    }

    static func int64(_ v: Any??) -> Int64? {
        guard let x = unwrap(v), !(x is String) else { return nil }
        if let n = x as? NSNumber, CFGetTypeID(n) == CFBooleanGetTypeID() { return nil }
        if let i = x as? Int64 { return i }
        if let i = x as? Int { return Int64(i) }
        if let d = x as? Double, d.isFinite, d == d.rounded(), abs(d) < 9.2e18 { return Int64(d) }
        return nil
    }

    static func int(_ v: Any??) -> Int? { int64(v).flatMap { Int(exactly: $0) } }
}

extension Stats {
    /// How a run record's difficulty reads on the boards and in lookups: "HARD" or "DITTO OFFICE" (`title`), "Hard"
    /// or "Ditto Office" (`word`). A hidden run's id ("ditto_office") reads as words. Kotlin twin: `RunLabel` in
    /// shared/…/stats/Records.kt (same vectors).
    public enum RunLabel {
        public static func title(_ difficulty: String) -> String {
            difficulty.replacingOccurrences(of: "_", with: " ").uppercased()
        }

        public static func word(_ difficulty: String) -> String {
            difficulty.split(separator: "_").map { w in w.prefix(1).uppercased() + w.dropFirst().lowercased() }.joined(separator: " ")
        }

        /// The last word of a phone's room header ("BOSS · ROOM 1/1 · DITTO OFFICE"): a hidden run (`specialRun`,
        /// e.g. "ditto_office") has its own numbers, so it names the run in place of the table's difficulty title.
        public static func header(specialRun: String, difficulty: String?) -> String? {
            specialRun.isEmpty ? difficulty : title(specialRun)
        }
    }
}
