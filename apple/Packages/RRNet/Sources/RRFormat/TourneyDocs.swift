import Foundation

// The PvP Tournament's two synced collections, as the write documents the Apple apps send, namespaced under
// `Tourney` (`Tourney.TournamentDoc`, …) so app files that also import RRShared, whose Kotlin twins are
// `TourneyDoc` / `TourneyEntryDoc`, need no module qualifiers.
// The Kotlin twin is shared/…/tournament/TourneyDocs.kt, which also holds the readers (the apps parse through their
// RRShared adapters; there is no Swift reader). Both are tested against the same JSON vectors (`TourneyDocsTest.kt`,
// `TourneyDocsTests.swift`). Change both together.
//
// Shapes (data-modeling skill: one writer per document, so plain REGISTER fields; composite object `_id`s carrying the
// scope, never copied into the body; a keyed MAP where entries are per player):
// - `tournaments`: `_id {eventId: "dev", tournamentId}`, written only by the host. `removed` is a MAP keyed by player id
//   (value: removal time, ms): REMOVE writes only `{_id, removed: {playerId: atMs}, updatedAt}`, and the per-key merge
//   of `INSERT … ON ID CONFLICT DO UPDATE` keeps the other keys ("a MAP overwrite keeps omitted keys"). Only
//   `removalDocument` writes `removed` (SKILL-FINDING SF-026: no skill says how an empty `removed: {}` merges, so it is never sent): the full registration document (OPEN, a relaunch) leaves it out, so no rewrite
//   can ever un-remove a player. A relaunch's rewrite keeps `createdAt`, `seed` and `status` from the document it read.
// - `tournamentEntries`: `_id {tournamentId, playerId}`, written only by that phone (test bots: by the host), always
//   as the full document with DO UPDATE. A withdrawal is the soft delete `withdrawn: true`, never a DELETE.
// - The frozen bracket (phase 3), also host-only: START writes `status: "running"`, `entrants`, `teams` (2v2 only), `matches`,
//   `startedAt`, `updatedAt`; a result writes only the changed `matches` (every field, nil as null), `updatedAt`, and on the
//   final `champion` + `status: "done"`. `entrants`, `teams` and `matches` are MAPs keyed by player / team / match id, never
//   arrays: an array is one last-write-wins register, so one result would rewrite the whole bracket, while the per-key merge
//   of DO UPDATE changes one match and keeps the rest (SKILL-FINDING SF-026 covers the MAP merge; only non-empty maps are
//   sent). The Kotlin `TourneyDocs.tournamentFromJson` is the only reader.
// Every document has `v` = 1; times are epoch ms; `seed` is in 1…2³¹−1. A nil `rules` / `protocol` is written as null,
// never left out: DO UPDATE keeps keys a document leaves out.

/// Namespace for the tournament documents (Swift write twins of shared/…/tournament/TourneyDocs.kt).
public enum Tourney {}

extension Tourney {
    public enum Collections {
        public static let tournaments = "tournaments"
        public static let entries = "tournamentEntries"
        /// The `_id.eventId` of every tournament (one event per build for now).
        public static let eventID = "dev"
        public static let version = 1
    }

    /// `format` on the wire.
    public enum Format: String, Sendable, Codable { case oneVOne = "1v1", twoVTwo = "2v2" }

    /// `status` on the wire. Phase 2 writes only `registration` and `cancelled`.
    public enum Status: String, Sendable, Codable { case registration, running, done, cancelled }

    /// One `tournaments` document, registration fields only (phase 3 adds entrants, teams, matches, currentMatchId, champion).
    public struct TournamentDoc: Equatable, Sendable {
        public var tournamentId: String
        public var hostPeerKey: String
        public var hostName: String
        public var format: Format
        public var status: Status
        /// Balance version; nil only on a document from a build before the field ("needs update").
        public var rules: Int?
        /// StreamHub protocol version; nil as `rules`.
        public var `protocol`: Int?
        public var eventName: String
        public var tableLabel: String
        public var seed: Int64
        public var createdAtMs: Int64
        public var updatedAtMs: Int64

        public init(tournamentId: String, hostPeerKey: String, hostName: String, format: Format, status: Status,
                    rules: Int?, protocol: Int?, eventName: String, tableLabel: String, seed: Int64,
                    createdAtMs: Int64, updatedAtMs: Int64) {
            self.tournamentId = tournamentId; self.hostPeerKey = hostPeerKey; self.hostName = hostName
            self.format = format; self.status = status; self.rules = rules; self.protocol = `protocol`
            self.eventName = eventName; self.tableLabel = tableLabel; self.seed = seed
            self.createdAtMs = createdAtMs; self.updatedAtMs = updatedAtMs
        }

        /// Every registration field except `removed`, for `INSERT INTO tournaments DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE`
        /// (OPEN, and a relaunch that re-adopts the registration). `removed` is written only by `removalDocument`, so this
        /// rewrite can never un-remove a player. On a relaunch, build it from the document read back: keep its
        /// `createdAt`, `seed` and `status`.
        public var writeDocument: [String: Any?] {
            [
                "_id": Tourney.id(tournamentId), "v": Collections.version,
                "hostPeerKey": hostPeerKey, "hostName": hostName, "format": format.rawValue, "status": status.rawValue,
                "rules": rules as Any?, "protocol": `protocol` as Any?, "eventName": eventName, "tableLabel": tableLabel,
                "seed": seed, "createdAt": createdAtMs, "updatedAt": updatedAtMs,
            ]
        }
    }

    /// One `tournamentEntries` document. `teamCode` "" = solo (and always "" in 1v1). `teamAtMs`: when the current
    /// `teamCode` was written. `bot`: a test entry the host wrote for `RR_TOURNEY_BOTS`. `teamCreator`: this entry made its
    /// `teamCode` with CREATE A TEAM, so it always keeps that team (shared `Teams.takeOrder`); false with no code and on
    /// an older build's entry.
    public struct EntryDoc: Equatable, Sendable {
        public var tournamentId: String
        public var playerId: String
        public var heroId: String
        public var name: String
        public var heroClass: String
        public var portraitId: Int
        public var peerKey: String
        public var deviceCode: String
        public var registeredAtMs: Int64
        public var withdrawn: Bool
        public var rules: Int?
        public var `protocol`: Int?
        public var teamCode: String
        public var teamAtMs: Int64
        public var bot: Bool
        public var teamCreator: Bool

        public init(tournamentId: String, playerId: String, heroId: String, name: String, heroClass: String, portraitId: Int,
                    peerKey: String, deviceCode: String, registeredAtMs: Int64, withdrawn: Bool, rules: Int?, protocol: Int?,
                    teamCode: String, teamAtMs: Int64, bot: Bool, teamCreator: Bool = false) {
            self.tournamentId = tournamentId; self.playerId = playerId; self.heroId = heroId; self.name = name
            self.heroClass = heroClass; self.portraitId = portraitId; self.peerKey = peerKey; self.deviceCode = deviceCode
            self.registeredAtMs = registeredAtMs; self.withdrawn = withdrawn; self.rules = rules; self.protocol = `protocol`
            self.teamCode = teamCode; self.teamAtMs = teamAtMs; self.bot = bot; self.teamCreator = teamCreator
        }

        /// Every field, for `INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE` (single writer).
        public var writeDocument: [String: Any?] {
            [
                "_id": ["tournamentId": tournamentId, "playerId": playerId], "v": Collections.version,
                "heroId": heroId, "name": name, "heroClass": heroClass, "portraitId": portraitId, "peerKey": peerKey,
                "deviceCode": deviceCode, "registeredAt": registeredAtMs, "withdrawn": withdrawn,
                "rules": rules as Any?, "protocol": `protocol` as Any?, "teamCode": teamCode, "teamAt": teamAtMs, "bot": bot,
                "teamCreator": teamCreator,
            ]
        }
    }

    /// `matches[id].status` on the wire (phase 3 writes `pending` and `done`).
    public enum MatchStatus: String, Sendable, Codable { case pending, called, live, done }

    /// `matches[id].how` on the wire; `test` is a host test result, never written by a played match.
    public enum MatchEnd: String, Sendable, Codable { case played, forfeit, test }

    /// One frozen entrant (`entrants[playerId]`); `name` is already resolved (never blank).
    public struct Entrant: Equatable, Sendable {
        public var playerId: String, heroId: String, name: String, heroClass: String
        public var portraitId: Int
        public var deviceCode: String
        public var bot: Bool
        public init(playerId: String, heroId: String, name: String, heroClass: String, portraitId: Int, deviceCode: String, bot: Bool) {
            self.playerId = playerId; self.heroId = heroId; self.name = name; self.heroClass = heroClass
            self.portraitId = portraitId; self.deviceCode = deviceCode; self.bot = bot
        }
    }

    /// One frozen team (`teams[id]`), 2v2 only: ids like "a+b", `members` are player ids.
    public struct Team: Equatable, Sendable {
        public var id: String, name: String
        public var members: [String]
        public init(id: String, members: [String], name: String) { self.id = id; self.members = members; self.name = name }
    }

    /// One bracket match (`matches[id]`, id "r<round>m<index>").
    public struct Match: Equatable, Sendable {
        public var id: String
        public var round: Int, index: Int
        public var teamA: String?, teamB: String?
        public var status: MatchStatus
        public var winner: String?
        public var how: MatchEnd?
        public var feedsMatch: String?
        public init(id: String, round: Int, index: Int, teamA: String? = nil, teamB: String? = nil, status: MatchStatus = .pending,
                    winner: String? = nil, how: MatchEnd? = nil, feedsMatch: String? = nil) {
            self.id = id; self.round = round; self.index = index; self.teamA = teamA; self.teamB = teamB
            self.status = status; self.winner = winner; self.how = how; self.feedsMatch = feedsMatch
        }
    }

    /// What START freezes. `teams` is empty in 1v1 (a team is its player).
    public struct Start: Equatable, Sendable {
        public var entrants: [Entrant], teams: [Team], matches: [Match]
        public init(entrants: [Entrant], teams: [Team], matches: [Match]) { self.entrants = entrants; self.teams = teams; self.matches = matches }
    }

    /// What a result changes: only the changed matches, and the champion when the final got its result. `reopen` (phase
    /// 6, Decision 4, Kotlin `LadderChange.reopen`): PLAY AGAIN on the final, so the tournament runs again.
    public struct Result: Equatable, Sendable {
        public var matches: [Match]
        public var champion: String?
        public var reopen: Bool
        public init(matches: [Match], champion: String?, reopen: Bool = false) {
            self.matches = matches; self.champion = champion; self.reopen = reopen
        }

        /// A change of the final's result (fix round 1): every one names the champion (a new winner, or a staff FORFEIT over
        /// the final's own result: shared `Match.correct`) or reopens it (PLAY AGAIN). The host's write guard takes only
        /// these for a finished tournament; a stale `called` / `live` of the final (computed from a document that had not
        /// shown its result yet) is refused, and the engine computes its next try again.
        public var changesFinal: Bool { reopen || champion != nil }
    }

    /// START: `{_id, status: "running", entrants, teams (2v2 only), matches, startedAt, updatedAt}`, with DO UPDATE. Nil match
    /// fields are left out (a round-2 match has no teams yet); the reader reads them as null.
    public static func startDocument(tournamentID: String, start: Start, atMs: Int64) -> [String: Any?] {
        var entrants: [String: Any] = [:]
        for e in start.entrants {
            entrants[e.playerId] = ["heroId": e.heroId, "name": e.name, "heroClass": e.heroClass, "portraitId": e.portraitId,
                                    "deviceCode": e.deviceCode, "bot": e.bot] as [String: Any]
        }
        var matches: [String: Any] = [:]
        for m in start.matches {
            var d: [String: Any] = ["round": m.round, "index": m.index, "status": m.status.rawValue]
            if let f = m.feedsMatch { d["feedsMatch"] = f }
            if let a = m.teamA { d["teamA"] = a }
            if let b = m.teamB { d["teamB"] = b }
            matches[m.id] = d
        }
        var doc: [String: Any?] = ["_id": id(tournamentID), "status": Status.running.rawValue, "entrants": entrants,
                                   "matches": matches, "startedAt": atMs, "updatedAt": atMs]
        if !start.teams.isEmpty {
            var teams: [String: Any] = [:]
            for t in start.teams { teams[t.id] = ["members": t.members, "name": t.name] as [String: Any] }
            doc["teams"] = teams
        }
        return doc
    }

    /// A result: `{_id, matches: {id: every field, nil as null}, updatedAt}`, plus `champion` and `status: "done"` when the
    /// final got its result, or (phase 6, `reopen`: PLAY AGAIN on the final) `champion: null` and `status: "running"`.
    /// Every match field is written (nil as null): DO UPDATE keeps keys a document leaves out.
    public static func resultDocument(tournamentID: String, result: Result, atMs: Int64) -> [String: Any?] {
        var matches: [String: [String: Any?]] = [:]
        for m in result.matches {
            matches[m.id] = ["round": m.round, "index": m.index, "status": m.status.rawValue, "teamA": m.teamA, "teamB": m.teamB,
                             "winner": m.winner, "how": m.how?.rawValue, "feedsMatch": m.feedsMatch]
        }
        var doc: [String: Any?] = ["_id": id(tournamentID), "matches": matches, "updatedAt": atMs]
        if let champion = result.champion {
            doc["champion"] = champion
            doc["status"] = Status.done.rawValue
        } else if result.reopen {
            // `.some(nil)`: the key stays, written as null (a plain `= nil` would remove it).
            doc["champion"] = .some(nil)
            doc["status"] = Status.running.rawValue
        }
        return doc
    }

    /// The host's relaunch rewrite of a running tournament: `{_id, hostPeerKey, hostName, updatedAt}`, with DO UPDATE.
    public static func hostDocument(tournamentID: String, hostPeerKey: String, hostName: String, atMs: Int64) -> [String: Any?] {
        ["_id": id(tournamentID), "hostPeerKey": hostPeerKey, "hostName": hostName, "updatedAt": atMs]
    }

    /// The host's partial write on a status change (CANCEL): `{_id, status, updatedAt}`, with DO UPDATE.
    public static func statusDocument(tournamentID: String, status: Status, atMs: Int64) -> [String: Any?] {
        ["_id": id(tournamentID), "status": status.rawValue, "updatedAt": atMs]
    }

    /// The host's partial write on REMOVE: `{_id, removed: {playerID: atMs}, updatedAt}`, with DO UPDATE; the MAP merge
    /// keeps the other removals.
    public static func removalDocument(tournamentID: String, playerID: String, atMs: Int64) -> [String: Any?] {
        ["_id": id(tournamentID), "removed": [playerID: atMs], "updatedAt": atMs]
    }

    static func id(_ tournamentID: String) -> [String: Any] {
        ["eventId": Collections.eventID, "tournamentId": tournamentID]
    }
}
