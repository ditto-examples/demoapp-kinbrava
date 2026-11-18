import Foundation
import RRProto

// Writes or checks proto/fixtures. Run from anywhere; paths are relative to this file.
let check = CommandLine.arguments.contains("--check")
let repoRoot = URL(fileURLWithPath: #filePath)  // tools/fixturegen/Sources/fixturegen/main.swift
    .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    .deletingLastPathComponent().deletingLastPathComponent()
let outDir = repoRoot.appendingPathComponent("proto/fixtures")

/// Canonical proto3 JSON (camelCase names, enums as names, bytes as base64, 64-bit ints as
/// strings), pretty-printed with sorted keys so the files diff cleanly.
func expectedJSON(_ e: RREnvelope) throws -> Data {
    let compact = try e.jsonUTF8Data()
    let object = try JSONSerialization.jsonObject(with: compact)
    var data = try JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
    data.append(0x0A)
    return data
}

var wanted: [String: Data] = [:]
for (name, envelope) in Fixtures.all {
    precondition(wanted["\(name).bin"] == nil, "duplicate fixture name \(name)")
    wanted["\(name).bin"] = try envelope.serializedData()
    wanted["\(name).expected.json"] = try expectedJSON(envelope)
}

let fm = FileManager.default
let existing = Set((try? fm.contentsOfDirectory(atPath: outDir.path)) ?? [])
    .filter { $0.hasSuffix(".bin") || $0.hasSuffix(".expected.json") }

if check {
    var problems: [String] = []
    for (file, data) in wanted.sorted(by: { $0.key < $1.key }) {
        let current = fm.contents(atPath: outDir.appendingPathComponent(file).path)
        if current == nil { problems.append("missing  \(file)") }
        else if current != data { problems.append("stale    \(file)") }
    }
    for file in existing.subtracting(wanted.keys).sorted() { problems.append("extra    \(file)") }
    if problems.isEmpty {
        print("fixtures up to date (\(wanted.count / 2) messages)")
    } else {
        print("proto/fixtures is out of date — run: swift run --package-path tools/fixturegen fixturegen")
        problems.forEach { print("  \($0)") }
        exit(1)
    }
} else {
    try fm.createDirectory(at: outDir, withIntermediateDirectories: true)
    for file in existing.subtracting(wanted.keys) { try fm.removeItem(at: outDir.appendingPathComponent(file)) }
    for (file, data) in wanted { try data.write(to: outDir.appendingPathComponent(file)) }
    print("wrote \(wanted.count / 2) fixtures to proto/fixtures")
}
