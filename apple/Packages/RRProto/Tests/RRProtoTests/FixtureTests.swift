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
}
