import Foundation
import Testing
import RRFormat

/// The `tournaments` and `tournamentEntries` write documents: the same JSON vectors as the Kotlin twin's
/// `TourneyDocsTest` (android/core/…/tournament). Change both together.
struct TourneyDocsTests {
    // same vectors as `TourneyDocsTest` / `TourneyDocsTests`
    static let vTournament = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","protocol":9,"removed":{"p9":1700000000500},"rules":7,"seed":123456789,"status":"registration","tableLabel":"Table 4","updatedAt":1700000000500,"v":1}"#
    /// The host's full registration write: `vTournament` without `removed` (only `removalDocument` writes that map).
    static let vTournamentWrite = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","protocol":9,"rules":7,"seed":123456789,"status":"registration","tableLabel":"Table 4","updatedAt":1700000000500,"v":1}"#
    static let vEntry = #"{"_id":{"playerId":"a1b2c3d4","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-1","name":"Vex","peerKey":"pkPhone01","portraitId":3,"protocol":9,"registeredAt":1700000001000,"rules":7,"teamAt":1700000002000,"teamCode":"KHAT","teamCreator":true,"v":1,"withdrawn":false}"#
    static let vEntryBot = #"{"_id":{"playerId":"bot-ABCD-1","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"bot":true,"deviceCode":"ABCD","heroClass":"warrior","heroId":"bot-ABCD-1","name":"Bot Bran","peerKey":"","portraitId":5,"protocol":9,"registeredAt":1700000001001,"rules":7,"teamAt":1700000001001,"teamCode":"","teamCreator":false,"v":1,"withdrawn":false}"#
    // same vectors as `TourneyDocsTest` (phase 3: the frozen bracket)
    static let vStart1v1Write = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2}},"matches":{"r1m0":{"feedsMatch":"r2m0","index":0,"round":1,"status":"pending","teamA":"p1","teamB":"p2"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p3","teamB":"p4"},"r2m0":{"index":0,"round":2,"status":"pending"}},"startedAt":1700000100000,"status":"running","updatedAt":1700000100000}"#
    static let vStart2v2Write = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2},"p5":{"bot":false,"deviceCode":"PH05","heroClass":"warrior","heroId":"hero-p5","name":"Kell","portraitId":4},"p6":{"bot":false,"deviceCode":"PH06","heroClass":"mage","heroId":"hero-p6","name":"Sora","portraitId":6},"p7":{"bot":false,"deviceCode":"PH07","heroClass":"cleric","heroId":"hero-p7","name":"Tamsin","portraitId":7},"p8":{"bot":false,"deviceCode":"PH08","heroClass":"rogue","heroId":"hero-p8","name":"Odo","portraitId":8}},"matches":{"r1m0":{"feedsMatch":"r2m0","index":0,"round":1,"status":"pending","teamA":"p1+p2","teamB":"p3+p4"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p5+p6","teamB":"p7+p8"},"r2m0":{"index":0,"round":2,"status":"pending"}},"startedAt":1700000100000,"status":"running","teams":{"p1+p2":{"members":["p1","p2"],"name":"Vex & Mara"},"p3+p4":{"members":["p3","p4"],"name":"Bran & Ione"},"p5+p6":{"members":["p5","p6"],"name":"Kell & Sora"},"p7+p8":{"members":["p7","p8"],"name":"Tamsin & Odo"}},"updatedAt":1700000100000}"#
    static let vResultWrite = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"matches":{"r1m0":{"feedsMatch":"r2m0","how":"test","index":0,"round":1,"status":"done","teamA":"p1","teamB":"p2","winner":"p1"},"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":null,"winner":null}},"updatedAt":1700000200000}"#
    static let vResultFinalWrite = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"champion":"p1","matches":{"r2m0":{"feedsMatch":null,"how":"test","index":0,"round":2,"status":"done","teamA":"p1","teamB":"p3","winner":"p1"}},"status":"done","updatedAt":1700000300000}"#
    // Phase 6 (Kotlin `V_RESULT_REOPEN_WRITE`): PLAY AGAIN on the final of vResultFinalWrite, `champion` null and `status`
    // "running". Kotlin reads it back (`aReopeningChangeWritesRunningAndNoChampion`); `Tourney.resultDocument` learns to write it in Task 2.
    static let vResultReopenWrite = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"champion":null,"matches":{"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":"p3","winner":null}},"status":"running","updatedAt":1700000500000}"#
    static let vHostWrite = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"hostName":"Booth iPad","hostPeerKey":"pkHost01","updatedAt":1700000400000}"#
    static let vTournamentRunning1v1 = #"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"createdAt":1700000000000,"entrants":{"p1":{"bot":false,"deviceCode":"PH01","heroClass":"mage","heroId":"hero-p1","name":"Vex","portraitId":3},"p2":{"bot":false,"deviceCode":"PH02","heroClass":"warrior","heroId":"hero-p2","name":"Mara","portraitId":5},"p3":{"bot":false,"deviceCode":"PH03","heroClass":"cleric","heroId":"hero-p3","name":"Bran","portraitId":1},"p4":{"bot":true,"deviceCode":"PH04","heroClass":"rogue","heroId":"hero-p4","name":"Ione","portraitId":2}},"eventName":"DevCon","format":"1v1","hostName":"Booth iPad","hostPeerKey":"pkHost01","matches":{"r1m0":{"feedsMatch":"r2m0","how":"test","index":0,"round":1,"status":"done","teamA":"p1","teamB":"p2","winner":"p1"},"r1m1":{"feedsMatch":"r2m0","index":1,"round":1,"status":"pending","teamA":"p3","teamB":"p4"},"r2m0":{"feedsMatch":null,"how":null,"index":0,"round":2,"status":"pending","teamA":"p1","teamB":null,"winner":null}},"protocol":9,"removed":{"p9":1700000000500},"rules":7,"seed":123456789,"startedAt":1700000100000,"status":"running","tableLabel":"Table 4","updatedAt":1700000200000,"v":1}"#
    static let tid = "3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"

    static let tournament = Tourney.TournamentDoc(
        tournamentId: tid, hostPeerKey: "pkHost01", hostName: "Booth iPad", format: .oneVOne, status: .registration,
        rules: 7, protocol: 9, eventName: "DevCon", tableLabel: "Table 4", seed: 123_456_789,
        createdAtMs: 1_700_000_000_000, updatedAtMs: 1_700_000_000_500)

    static let entry = Tourney.EntryDoc(
        tournamentId: tid, playerId: "a1b2c3d4", heroId: "hero-1", name: "Vex", heroClass: "mage", portraitId: 3,
        peerKey: "pkPhone01", deviceCode: "PH01", registeredAtMs: 1_700_000_001_000, withdrawn: false,
        rules: 7, protocol: 9, teamCode: "KHAT", teamAtMs: 1_700_000_002_000, bot: false, teamCreator: true)

    static let botEntry = Tourney.EntryDoc(
        tournamentId: tid, playerId: "bot-ABCD-1", heroId: "bot-ABCD-1", name: "Bot Bran", heroClass: "warrior", portraitId: 5,
        peerKey: "", deviceCode: "ABCD", registeredAtMs: 1_700_000_001_001, withdrawn: false,
        rules: 7, protocol: 9, teamCode: "", teamAtMs: 1_700_000_001_001, bot: true)

    private static func object(_ json: String) -> NSDictionary {
        try! JSONSerialization.jsonObject(with: Data(json.utf8)) as! NSDictionary
    }

    /// A write document (nil = JSON null) as JSON would carry it, so Swift Ints/Bools compare like the parsed vector's NSNumbers.
    private static func viaJSON(_ doc: [String: Any?]) -> NSDictionary {
        func plain(_ v: Any?) -> Any {
            guard let v else { return NSNull() }
            if let d = v as? [String: Any?] { return d.mapValues(plain) }
            if let d = v as? [String: Any] { return d.mapValues { plain($0) } }
            return v
        }
        let data = try! JSONSerialization.data(withJSONObject: doc.mapValues(plain), options: [.sortedKeys])
        return object(String(data: data, encoding: .utf8)!)
    }

    @Test func tournamentWriteDocumentMatchesTheVector() {
        // The full registration document leaves `removed` out, so a relaunch's rewrite can never touch a removal.
        #expect(Self.vTournamentWrite == Self.vTournament.replacingOccurrences(of: #""removed":{"p9":1700000000500},"#, with: ""))
        #expect(Self.viaJSON(Self.tournament.writeDocument) == Self.object(Self.vTournamentWrite))
        #expect(!Self.tournament.writeDocument.keys.contains("removed"))
    }

    @Test func entryWriteDocumentMatchesTheVector() {
        #expect(Self.viaJSON(Self.entry.writeDocument) == Self.object(Self.vEntry))
        #expect(Self.viaJSON(Self.botEntry.writeDocument) == Self.object(Self.vEntryBot))
        #expect(Set(Self.entry.writeDocument.keys) == ["_id", "v", "heroId", "name", "heroClass", "portraitId", "peerKey",
                                                       "deviceCode", "registeredAt", "withdrawn", "rules", "protocol",
                                                       "teamCode", "teamAt", "bot", "teamCreator"])
    }

    @Test func missingVersionsAreWrittenAsNull() {
        // DO UPDATE keeps keys a document leaves out, so a nil must be written as null, never left out.
        var e = Self.entry
        e.rules = nil
        e.protocol = nil
        let w = e.writeDocument
        #expect(w.keys.contains("rules") && w.keys.contains("protocol"))
        #expect((w["rules"] ?? nil) == nil && (w["protocol"] ?? nil) == nil)
        var t = Self.tournament
        t.rules = nil
        t.protocol = nil
        #expect(t.writeDocument.keys.contains("rules") && t.writeDocument.keys.contains("protocol"))
        #expect(Self.viaJSON(t.writeDocument)["rules"] is NSNull)
    }

    @Test func statusAndRemovalDocumentsAreMinimal() {
        let s = Tourney.statusDocument(tournamentID: Self.tid, status: .cancelled, atMs: 1_700_000_009_000)
        #expect(Set(s.keys) == ["_id", "status", "updatedAt"])
        #expect(Self.viaJSON(s) == Self.object(#"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"status":"cancelled","updatedAt":1700000009000}"#))
        let r = Tourney.removalDocument(tournamentID: Self.tid, playerID: "p2", atMs: 1_700_000_009_500)
        #expect(Set(r.keys) == ["_id", "removed", "updatedAt"])
        #expect(Self.viaJSON(r) == Self.object(#"{"_id":{"eventId":"dev","tournamentId":"3f0c2a8e-6b1d-4c7e-9a52-0d4e8b7f1a90"},"removed":{"p2":1700000009500},"updatedAt":1700000009500}"#))
    }

    @Test func numbersAreNotBooleans() {
        // The Kotlin reader rejects a 1 where a Bool belongs and a Bool where a number belongs, so the written JSON must
        // carry real Bools and real numbers.
        let e = Self.viaJSON(Self.botEntry.writeDocument)
        for key in ["bot", "withdrawn", "teamCreator"] {
            #expect(CFGetTypeID(e[key] as! NSNumber) == CFBooleanGetTypeID(), "\(key) is a Bool")
        }
        for key in ["portraitId", "registeredAt", "teamAt", "rules", "protocol", "v"] {
            #expect(CFGetTypeID(e[key] as! NSNumber) != CFBooleanGetTypeID(), "\(key) is a number")
        }
        let t = Self.viaJSON(Self.tournament.writeDocument)
        for key in ["seed", "createdAt", "updatedAt", "rules", "protocol", "v"] {
            #expect(CFGetTypeID(t[key] as! NSNumber) != CFBooleanGetTypeID(), "\(key) is a number")
        }
        let r = Self.viaJSON(Tourney.removalDocument(tournamentID: Self.tid, playerID: "p2", atMs: 1))
        #expect(CFGetTypeID((r["removed"] as! NSDictionary)["p2"] as! NSNumber) != CFBooleanGetTypeID())
    }

    @Test func theCollectionNamesAreFixed() {
        #expect(Tourney.Collections.tournaments == "tournaments")
        #expect(Tourney.Collections.entries == "tournamentEntries")
        #expect(Tourney.Collections.eventID == "dev")
        #expect(Tourney.Collections.version == 1)
        #expect(Tourney.Format.oneVOne.rawValue == "1v1" && Tourney.Format.twoVTwo.rawValue == "2v2")
        #expect([Tourney.Status.registration, .running, .done, .cancelled].map(\.rawValue) == ["registration", "running", "done", "cancelled"])
    }

    // MARK: the frozen bracket (phase 3)

    static let names: [(id: String, name: String, cls: String, portrait: Int)] = [
        ("p1", "Vex", "mage", 3), ("p2", "Mara", "warrior", 5), ("p3", "Bran", "cleric", 1), ("p4", "Ione", "rogue", 2),
        ("p5", "Kell", "warrior", 4), ("p6", "Sora", "mage", 6), ("p7", "Tamsin", "cleric", 7), ("p8", "Odo", "rogue", 8),
    ]

    static func entrant(_ i: Int) -> Tourney.Entrant {
        let n = names[i]
        return Tourney.Entrant(playerId: n.id, heroId: "hero-" + n.id, name: n.name, heroClass: n.cls, portraitId: n.portrait,
                               deviceCode: "PH0" + String(n.id.dropFirst()), bot: n.id == "p4")
    }

    static let start1v1 = Tourney.Start(
        entrants: (0..<4).map(entrant), teams: [],
        matches: [
            Tourney.Match(id: "r1m0", round: 1, index: 0, teamA: "p1", teamB: "p2", feedsMatch: "r2m0"),
            Tourney.Match(id: "r1m1", round: 1, index: 1, teamA: "p3", teamB: "p4", feedsMatch: "r2m0"),
            Tourney.Match(id: "r2m0", round: 2, index: 0),
        ])

    static let start2v2 = Tourney.Start(
        entrants: (0..<8).map(entrant),
        teams: [
            Tourney.Team(id: "p1+p2", members: ["p1", "p2"], name: "Vex & Mara"),
            Tourney.Team(id: "p3+p4", members: ["p3", "p4"], name: "Bran & Ione"),
            Tourney.Team(id: "p5+p6", members: ["p5", "p6"], name: "Kell & Sora"),
            Tourney.Team(id: "p7+p8", members: ["p7", "p8"], name: "Tamsin & Odo"),
        ],
        matches: [
            Tourney.Match(id: "r1m0", round: 1, index: 0, teamA: "p1+p2", teamB: "p3+p4", feedsMatch: "r2m0"),
            Tourney.Match(id: "r1m1", round: 1, index: 1, teamA: "p5+p6", teamB: "p7+p8", feedsMatch: "r2m0"),
            Tourney.Match(id: "r2m0", round: 2, index: 0),
        ])

    @Test func startDocument1v1MatchesTheVector() {
        let d = Tourney.startDocument(tournamentID: Self.tid, start: Self.start1v1, atMs: 1_700_000_100_000)
        #expect(Self.viaJSON(d) == Self.object(Self.vStart1v1Write))
        #expect(!d.keys.contains("teams"))
        #expect(Set(d.keys) == ["_id", "status", "entrants", "matches", "startedAt", "updatedAt"])
    }

    @Test func startDocument2v2MatchesTheVector() {
        let d = Tourney.startDocument(tournamentID: Self.tid, start: Self.start2v2, atMs: 1_700_000_100_000)
        #expect(Self.viaJSON(d) == Self.object(Self.vStart2v2Write))
        #expect(d.keys.contains("teams"))
    }

    static let resultMatches: [Tourney.Match] = [
        Tourney.Match(id: "r1m0", round: 1, index: 0, teamA: "p1", teamB: "p2", status: .done, winner: "p1", how: .test, feedsMatch: "r2m0"),
        Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: "p1"),
    ]

    @Test func resultDocumentMatchesTheVector() {
        let d = Tourney.resultDocument(tournamentID: Self.tid, result: Tourney.Result(matches: Self.resultMatches, champion: nil), atMs: 1_700_000_200_000)
        #expect(Self.viaJSON(d) == Self.object(Self.vResultWrite))
        #expect(Set(d.keys) == ["_id", "matches", "updatedAt"])
        // every field of a match is written, nil as null (DO UPDATE keeps keys a document leaves out)
        let m = (Self.viaJSON(d)["matches"] as! NSDictionary)["r2m0"] as! NSDictionary
        #expect(m["winner"] is NSNull && m["how"] is NSNull && m["teamB"] is NSNull && m["feedsMatch"] is NSNull)
    }

    @Test func finalResultAddsChampionAndDone() {
        let final = Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: "p1", teamB: "p3", status: .done, winner: "p1", how: .test)
        let d = Tourney.resultDocument(tournamentID: Self.tid, result: Tourney.Result(matches: [final], champion: "p1"), atMs: 1_700_000_300_000)
        #expect(Self.viaJSON(d) == Self.object(Self.vResultFinalWrite))
        #expect(Set(d.keys) == ["_id", "matches", "updatedAt", "champion", "status"])
    }

    /// Phase 6 (Decision 4, Task 1 ruling 2): PLAY AGAIN on the final writes `champion: null` and `status: "running"`, the
    /// shared vector the Kotlin reader reads back (`aReopeningChangeWritesRunningAndNoChampion`).
    @Test func aReopeningResultWritesRunningAndNoChampion() {
        let final = Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: "p1", teamB: "p3", status: .pending)
        let d = Tourney.resultDocument(tournamentID: Self.tid, result: Tourney.Result(matches: [final], champion: nil, reopen: true),
                                       atMs: 1_700_000_500_000)
        #expect(Self.viaJSON(d) == Self.object(Self.vResultReopenWrite))
        #expect(Set(d.keys) == ["_id", "matches", "updatedAt", "champion", "status"])
        #expect(Self.viaJSON(d)["champion"] is NSNull)
        // without reopen, no champion and no status are written
        let plain = Tourney.resultDocument(tournamentID: Self.tid, result: Tourney.Result(matches: [final], champion: nil), atMs: 1)
        #expect(Set(plain.keys) == ["_id", "matches", "updatedAt"])
    }

    /// Fix round 1: the host's finished-tournament guard takes a change of the final's result (a champion or a reopen),
    /// never a stale call or restart of the final.
    @Test func aChangeOfTheFinalIsKnown() {
        let final = Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: "p1", teamB: "p3", status: .done, winner: "p3", how: .forfeit)
        #expect(Tourney.Result(matches: [final], champion: "p3").changesFinal)
        let staleRestart = Tourney.Match(id: "r2m0", round: 2, index: 0, teamA: "p1", teamB: "p3", status: .called)
        #expect(!Tourney.Result(matches: [staleRestart], champion: nil).changesFinal)
        #expect(Tourney.Result(matches: [], champion: "p1").changesFinal)
        #expect(Tourney.Result(matches: [], champion: nil, reopen: true).changesFinal)
        #expect(!Tourney.Result(matches: Self.resultMatches.filter { $0.id == "r1m0" }, champion: nil).changesFinal)
    }

    @Test func hostDocumentIsMinimal() {
        let d = Tourney.hostDocument(tournamentID: Self.tid, hostPeerKey: "pkHost01", hostName: "Booth iPad", atMs: 1_700_000_400_000)
        #expect(Set(d.keys) == ["_id", "hostPeerKey", "hostName", "updatedAt"])
        #expect(Self.viaJSON(d) == Self.object(Self.vHostWrite))
    }

    @Test func aStartLeavesNilMatchFieldsOut() {
        let d = Tourney.startDocument(tournamentID: Self.tid, start: Self.start1v1, atMs: 1)
        let r2 = (d["matches"] as! [String: [String: Any]])["r2m0"]!
        #expect(Set(r2.keys) == ["round", "index", "status"])
        #expect(r2["winner"] == nil && r2["how"] == nil && r2["teamA"] == nil)
    }

    @Test func theWireWordsAreFixed() {
        #expect([Tourney.MatchStatus.pending, .called, .live, .done].map(\.rawValue) == ["pending", "called", "live", "done"])
        #expect([Tourney.MatchEnd.played, .forfeit, .test].map(\.rawValue) == ["played", "forfeit", "test"])
    }

    /// 32 players: 1v1 has 31 matches, 2v2 has 16 teams of "a+b" ids and 15 matches. Over Bluetooth a document should stay
    /// in the single-digit-KB range (data-modeling `performance.md`); the budget here is 12 KiB.
    @Test func aFullBracketFitsTheBluetoothBudget() throws {
        func hex(_ i: Int) -> String { String(format: "%032x", i &* 7_919 &+ 0x1234_5678_9abc) }
        func letters(_ i: Int) -> String { String((0..<16).map { Character(UnicodeScalar(UInt8(97 + (i + $0) % 26))) }) }
        let entrants = (0..<32).map { i in
            Tourney.Entrant(playerId: hex(i), heroId: UUID().uuidString.lowercased(), name: letters(i), heroClass: "warrior",
                            portraitId: i % 12, deviceCode: "PH\(i)", bot: false)
        }
        func matches(_ teams: [String]) -> [Tourney.Match] {
            var out: [Tourney.Match] = []
            var round = 1, width = teams.count / 2
            while width >= 1 {
                for i in 0..<width {
                    let next = width > 1 ? "r\(round + 1)m\(i / 2)" : nil
                    out.append(round == 1
                        ? Tourney.Match(id: "r1m\(i)", round: 1, index: i, teamA: teams[2 * i], teamB: teams[2 * i + 1], feedsMatch: next)
                        : Tourney.Match(id: "r\(round)m\(i)", round: round, index: i, feedsMatch: next))
                }
                round += 1; width /= 2
            }
            return out
        }
        let ids = entrants.map(\.playerId)
        let teams = (0..<16).map { Tourney.Team(id: ids[2 * $0] + "+" + ids[2 * $0 + 1], members: [ids[2 * $0], ids[2 * $0 + 1]], name: letters(2 * $0) + " & " + letters(2 * $0 + 1)) }
        let m1 = matches(ids), m2 = matches(teams.map(\.id))
        #expect(m1.count == 31 && m2.count == 15)
        let docs = [Tourney.startDocument(tournamentID: Self.tid, start: Tourney.Start(entrants: entrants, teams: [], matches: m1), atMs: 1_700_000_100_000),
                    Tourney.startDocument(tournamentID: Self.tid, start: Tourney.Start(entrants: entrants, teams: teams, matches: m2), atMs: 1_700_000_100_000)]
        for (label, doc) in zip(["1v1", "2v2"], docs) {
            let bytes = try JSONSerialization.data(withJSONObject: doc.compactMapValues { $0 }).count
            print("start document \(label): \(bytes) bytes")
            #expect(bytes < 12 * 1024)
        }
    }
}
