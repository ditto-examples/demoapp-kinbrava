import Foundation
import Testing
import RRFormat

/// Stats record documents: the same JSON vectors as the Kotlin twin's `RecordDocsTest` (android/core/…/stats).
/// Change both together.
struct StatsRecordsTests {
    static let codeHash = "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c"
    static let arenaHash = "0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7"

    static let runJSON = #"{"_id":{"hostCode":"ABCD","runId":"run-1"},"difficulty":"normal","endedAtMs":1763600300000,"eventName":"DevCon","hasBots":true,"outcome":"won","players":{"bot-2":{"characterName":"Bran","classId":"warrior","damage":800,"deviceCode":"ABCD","healing":0,"isBot":true,"portraitId":5,"saves":0,"seat":1},"hero-1":{"characterName":"Mira","classId":"cleric","codeHash":"043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c","damage":120,"deviceCode":"PH01","healing":450,"isBot":false,"portraitId":3,"saves":1,"seat":0}},"roomsCleared":4,"score":1500,"startedAtMs":1763600000000,"tableLabel":"Table 1","team":["bot-2","hero-1"],"v":1}"#

    static let arenaJSON = #"{"_id":{"heroId":"hero-1","matchId":"match-9"},"characterName":"Mira","classId":"cleric","codeHash":"0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7","damageDealt":340,"deviceCode":"PH01","hasBots":false,"hpLeft":120,"opponent":{"characterName":"Tess","classId":"rogue","deviceCode":"PH07","heroId":"hero-7","portraitId":8},"outcome":"win","playedAtMs":1763600400000,"portraitId":3,"v":1}"#

    static let claimJSON = #"{"_id":{"codeHash":"043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c","hostCode":"HQ12"},"claimedAtMs":1763600500000,"kind":"run","recordId":"run-1","v":1}"#

    static let run = Stats.RunRecord(
        runId: "run-1", startedAtMs: 1_763_600_000_000, endedAtMs: 1_763_600_300_000, hostCode: "ABCD", tableLabel: "Table 1",
        eventName: "DevCon", difficulty: "normal", outcome: .won, score: 1_500, roomsCleared: 4,
        players: [
            Stats.RunPlayerRow(heroId: "hero-1", deviceCode: "PH01", characterName: "Mira", classId: "cleric", portraitId: 3,
                         isBot: false, damage: 120, healing: 450, saves: 1, codeHash: codeHash),
            Stats.RunPlayerRow(heroId: "bot-2", deviceCode: "ABCD", characterName: "Bran", classId: "warrior", portraitId: 5,
                         isBot: true, damage: 800, healing: 0, saves: 0, codeHash: nil),
        ])

    static let arena = Stats.ArenaRecord(
        matchId: "match-9", playedAtMs: 1_763_600_400_000, eventName: nil,
        me: Stats.ArenaSide(heroId: "hero-1", deviceCode: "PH01", characterName: "Mira", classId: "cleric", portraitId: 3),
        opponent: Stats.ArenaSide(heroId: "hero-7", deviceCode: "PH07", characterName: "Tess", classId: "rogue", portraitId: 8),
        outcome: .win, hpLeft: 120, damageDealt: 340, hasBots: false, codeHash: arenaHash)

    static let claim = Stats.ClaimRecord(codeHash: codeHash, kind: .run, recordId: "run-1", hostCode: "HQ12", claimedAtMs: 1_763_600_500_000)

    private static func object(_ json: String) -> NSDictionary {
        try! JSONSerialization.jsonObject(with: Data(json.utf8)) as! NSDictionary
    }

    /// The document as JSON would carry it (so Swift Ints/Bools compare like the parsed vector's NSNumbers).
    private static func viaJSON(_ doc: [String: Any]) -> NSDictionary {
        object(String(data: try! JSONSerialization.data(withJSONObject: doc), encoding: .utf8)!)
    }

    @Test func theInitializerSortsTheTeamAndFlagsBots() {
        #expect(Self.run.team == ["bot-2", "hero-1"])
        #expect(Self.run.hasBots)
        #expect(Stats.RunRecord.teamKey(["b", "a", "b"]) == ["a", "b"])
    }

    @Test func documentsMatchTheVectors() {
        #expect(Self.viaJSON(Self.run.document) == Self.object(Self.runJSON))
        #expect(Self.viaJSON(Self.arena.document) == Self.object(Self.arenaJSON))
        #expect(Self.viaJSON(Self.claim.document) == Self.object(Self.claimJSON))
    }

    @Test func nonesAreLeftOut() {
        let players = Self.run.document["players"] as! [String: Any]
        #expect((players["bot-2"] as! [String: Any])["codeHash"] == nil)
        #expect(Self.arena.document["eventName"] == nil)
    }

    @Test func documentsReadBack() {
        #expect(Stats.RunRecord(json: Self.runJSON) == Self.run)
        #expect(Stats.ArenaRecord(json: Self.arenaJSON) == Self.arena)
        #expect(Stats.ClaimRecord(json: Self.claimJSON) == Self.claim)
        // Ditto's item.value hands back native Swift values.
        #expect(Stats.RunRecord(document: Self.run.document) == Self.run)
        #expect(Stats.ArenaRecord(document: Self.arena.document) == Self.arena)
        #expect(Stats.ClaimRecord(document: Self.claim.document) == Self.claim)
    }

    /// The written form keeps every optional field, as null when it has no value, so a re-sent DO UPDATE (a per-key MAP
    /// merge) never keeps an older write's event name or code hash; it still reads back as the same record.
    @Test func writeDocumentsKeepEveryOptionalFieldAsNull() {
        var run = Self.run
        run.eventName = nil
        if !run.players.isEmpty { run.players[0].codeHash = nil }
        let w = run.writeDocument
        #expect(w.keys.contains("eventName"))
        #expect((w["eventName"] ?? nil) == nil)
        let players = (w["players"] ?? nil) as? [String: Any?] ?? [:]
        for row in players.values {
            #expect(((row as? [String: Any?]) ?? [:]).keys.contains("codeHash"), "every row writes its codeHash, null for none")
        }
        #expect(Stats.RunRecord(document: w) == run)
        var arena = Self.arena
        arena.codeHash = nil
        arena.eventName = nil
        let a = arena.writeDocument
        #expect(a.keys.contains("codeHash") && a.keys.contains("eventName"))
        #expect(Stats.ArenaRecord(document: a) == arena)
        #expect(a.keys.contains("selfBot"), "a record without the field writes an explicit null")
    }

    @Test func selfBotRoundTripsAndAMissingFieldReadsAsNil() {
        #expect(Self.arena.selfBot == nil)
        #expect(Self.arena.document["selfBot"] == nil, "the compact form leaves it out")
        #expect(Stats.ArenaRecord(json: Self.arenaJSON)?.selfBot == nil)
        for v in [true, false] {
            var r = Self.arena
            r.selfBot = v
            #expect(Stats.ArenaRecord(document: r.document) == r)
            #expect(Stats.ArenaRecord(document: r.writeDocument) == r)
            #expect(r.document["selfBot"] as? Bool == v)
        }
    }

    @Test func readingToleratesFloatsExtraFieldsAndKeyOrder() {
        let json = #"{"v":2,"extra":{"x":1},"recordId":"run-1","kind":"arena","claimedAtMs":1.7636005E12,"_id":{"hostCode":"HQ12","codeHash":"h"}}"#
        #expect(Stats.ClaimRecord(json: json) == Stats.ClaimRecord(codeHash: "h", kind: .arena, recordId: "run-1", hostCode: "HQ12", claimedAtMs: 1_763_600_500_000))
    }

    @Test func brokenDocumentsAreSkipped() {
        #expect(Stats.RunRecord(json: "not json") == nil)
        #expect(Stats.RunRecord(json: #"{"_id":"flat"}"#) == nil)
        #expect(Stats.RunRecord(json: Self.runJSON.replacingOccurrences(of: "\"won\"", with: "\"exploded\"")) == nil)
        #expect(Stats.ArenaRecord(json: Self.arenaJSON.replacingOccurrences(of: "\"opponent\"", with: "\"rival\"")) == nil)
        #expect(Stats.ClaimRecord(json: #"{"_id":{"codeHash":"h"},"kind":"run","recordId":"r","claimedAtMs":1}"#) == nil)
    }

    @Test func theTeamIsAlwaysWorkedOutFromThePlayers() {
        let wrong = Self.runJSON.replacingOccurrences(of: #""team":["bot-2","hero-1"]"#, with: #""team":["ghost","hero-1"]"#)
        #expect(Stats.RunRecord(json: wrong)?.team == ["bot-2", "hero-1"])
        let missing = Self.runJSON.replacingOccurrences(of: #","team":["bot-2","hero-1"]"#, with: "")
        #expect(Stats.RunRecord(json: missing)?.team == ["bot-2", "hero-1"])
        #expect(Stats.RunRecord(json: Self.runJSON.replacingOccurrences(of: #""hasBots":true"#, with: #""hasBots":false"#))?.hasBots == true)
    }

    @Test func numbersAreNotBooleans() {
        // Kotlin rejects a 1 where a Bool belongs; so must Swift (JSON and native Ditto values alike).
        #expect(Stats.ArenaRecord(json: Self.arenaJSON.replacingOccurrences(of: #""hasBots":false"#, with: #""hasBots":0"#)) == nil)
        var doc = Self.arena.document
        doc["hasBots"] = 0
        #expect(Stats.ArenaRecord(document: doc) == nil)
        // …and a Bool is not a number.
        doc = Self.arena.document
        doc["hpLeft"] = true
        #expect(Stats.ArenaRecord(document: doc) == nil)
    }

    @Test func theCollectionNamesAreFixed() {
        #expect(Stats.Collections.runs == "runs")
        #expect(Stats.Collections.arenaResults == "arenaResults")
        #expect(Stats.Collections.claims == "claims")
    }

    // Run labels: the same vectors as the Kotlin twin's `RunLabelTest` (android/core/…/stats).
    @Test func normalRunsReadAsBefore() {
        #expect(["easy", "normal", "hard"].map(Stats.RunLabel.title) == ["EASY", "NORMAL", "HARD"])
        #expect(["easy", "normal", "hard"].map(Stats.RunLabel.word) == ["Easy", "Normal", "Hard"])
    }

    @Test func dittoOfficeRunsReadDittoOffice() {
        #expect(Stats.RunLabel.title("ditto_office") == "DITTO OFFICE")
        #expect(Stats.RunLabel.word("ditto_office") == "Ditto Office")
    }

    @Test func oddStoredWordsStillRead() {
        #expect(Stats.RunLabel.title("") == "")
        #expect(Stats.RunLabel.word("") == "")
        #expect(Stats.RunLabel.title("some_other_run") == "SOME OTHER RUN")
        #expect(Stats.RunLabel.word("some_other_run") == "Some Other Run")
    }

    @Test func theRoomHeaderNamesAHiddenRunInPlaceOfTheDifficulty() {
        #expect(Stats.RunLabel.header(specialRun: "ditto_office", difficulty: "NORMAL") == "DITTO OFFICE")
        #expect(Stats.RunLabel.header(specialRun: "ditto_office", difficulty: nil) == "DITTO OFFICE")
        #expect(Stats.RunLabel.header(specialRun: "", difficulty: "HARD") == "HARD")
        #expect(Stats.RunLabel.header(specialRun: "", difficulty: nil) == nil)
    }
}
