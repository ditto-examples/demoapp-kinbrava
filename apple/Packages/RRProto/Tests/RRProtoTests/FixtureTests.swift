import Foundation
import RRProto
import Testing

/// Checks the generated Swift code against proto/fixtures (written by tools/fixturegen).
/// The Kotlin side runs the same checks in android/proto, so both decode identical bytes.
struct FixtureTests {
    static let fixturesDir = URL(fileURLWithPath: #filePath)  // Tests/RRProtoTests/FixtureTests.swift
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .appendingPathComponent("proto/fixtures")

    static let names: [String] = {
        let files = (try? FileManager.default.contentsOfDirectory(atPath: fixturesDir.path)) ?? []
        return files.filter { $0.hasSuffix(".bin") }.map { String($0.dropLast(4)) }.sorted()
    }()

    @Test func fixturesExist() {
        #expect(Self.names.count >= 25, "expected a fixture per Envelope body in \(Self.fixturesDir.path)")
    }

    @Test(arguments: names)
    func decodesToExpectedValues(name: String) throws {
        let bytes = try Data(contentsOf: Self.fixturesDir.appendingPathComponent("\(name).bin"))
        let json = try Data(contentsOf: Self.fixturesDir.appendingPathComponent("\(name).expected.json"))
        let fromBinary = try RREnvelope(serializedBytes: bytes)
        let fromJSON = try RREnvelope(jsonUTF8Data: json)
        #expect(fromBinary == fromJSON, "\(name): binary and expected JSON disagree")
        #expect(fromBinary.body != nil, "\(name): Envelope has no body")
        #expect(fromBinary.unknownFields.data.isEmpty, "\(name): unknown fields — schema out of date?")
    }

    @Test(arguments: names)
    func reencodesToSameBytes(name: String) throws {
        let bytes = try Data(contentsOf: Self.fixturesDir.appendingPathComponent("\(name).bin"))
        let decoded = try RREnvelope(serializedBytes: bytes)
        #expect(try decoded.serializedData() == bytes, "\(name): re-encoding changed the bytes")
    }

    /// Proto3 `optional`: set-to-zero and unset must stay different ("hovering door 0" vs "not hovering").
    @Test func optionalPresenceSurvives() throws {
        let zero = try RREnvelope(serializedBytes: Data(contentsOf: Self.fixturesDir.appendingPathComponent("DoorHover_Zero.bin")))
        let unset = try RREnvelope(serializedBytes: Data(contentsOf: Self.fixturesDir.appendingPathComponent("DoorHover_Unset.bin")))
        #expect(zero.doorHover.hasDoorIndex && zero.doorHover.doorIndex == 0)
        #expect(!unset.doorHover.hasDoorIndex)
    }

    private func load(_ name: String) throws -> RREnvelope {
        try RREnvelope(serializedBytes: Data(contentsOf: Self.fixturesDir.appendingPathComponent("\(name).bin")))
    }

    /// Protocol 12 (PvP Tournament 2v2): the new fields survive, and the 1v1 fixtures keep them at their defaults.
    @Test func twoVTwoFieldsSurvive() throws {
        let seats = try load("TourneySeat_Team").tourneyMatch.seats
        #expect(seats.map(\.slot) == [0, 1, 2, 3] && seats.map(\.team) == [0, 0, 1, 1])
        #expect(try load("TourneyWelcome_Team").tourneyWelcome.team == 1)
        let outcome = try load("TourneyOutcome_WinnerTeam").tourneyMatch.outcome
        #expect(outcome.winnerTeam == 1 && outcome.hpPerMille.count == 4)
        #expect(try load("TourneyHeroState_Guarded").tourneyState.heroes.map(\.guarded) == [false, true, false, false])
        let a = try load("TourneyAssist").tourneyAssist
        #expect([a.casterSlot, a.targetSlot, a.cardID, a.healed, a.power] == [2, 3, 316, 14, 3])
        #expect(a.revived && a.shielded && a.guarded)
        let guarded = try load("TourneyHit_Guarded").tourneyHit
        #expect(guarded.targetSlot == 2 && guarded.hasAimedSlot && guarded.aimedSlot == 3)
        // 1v1 is unchanged: the new fields stay at their defaults (aimed_slot unset)
        let finished = try load("TourneyMatch_Finished").tourneyMatch
        #expect(finished.seats.map(\.team) == [0, 0] && finished.outcome.winnerTeam == 0)
        #expect(try load("TourneyWelcome_Fighter").tourneyWelcome.team == 0)
        #expect(try !load("TourneyHit").tourneyHit.hasAimedSlot)
        #expect(try load("TourneyState_Fighter").tourneyState.blockedCards == [1012])
        #expect(try load("TourneyState_Spectator").tourneyState.blockedCards.isEmpty)
        #expect(try load("TourneyState_Fighter").tourneyState.heroes.allSatisfy { !$0.guarded })
    }

    /// Protocol 13 (booth ping): a phone that only keeps a link open to the iPad gets role LINKED and no match.
    @Test func linkedWelcomeSurvives() throws {
        let w = try load("TourneyWelcome_Linked").tourneyWelcome
        #expect(w.role == .linked && w.matchID == "" && !w.full)
    }
}
