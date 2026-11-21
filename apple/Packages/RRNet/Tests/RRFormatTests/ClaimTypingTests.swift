import Testing
import RRFormat

/// The host's ENTER CODE field: the same vectors as the Kotlin twin's `ClaimTypingTest`. Change both together.
struct ClaimTypingTests {
    typealias C = Stats.ClaimCode

    static let vectors: [(String, String, C.TypingState, String)] = [
        ("", "", .empty, ""),
        ("  ", "", .empty, ""),
        ("7kq4", "RR-7KQ4", .partial, ""),
        ("7KQ42", "RR-7KQ4-2", .partial, ""),
        ("7KQ42M9XP", "RR-7KQ4-2M9X-P", .partial, ""),
        ("rr-7kq4-2m9x-pa7", "RR-7KQ4-2M9X-PA7", .complete, ""),
        ("RR7KQ42M9XPA7", "RR-7KQ4-2M9X-PA7", .complete, ""),
        ("7KQ42M9XPA7", "RR-7KQ4-2M9X-PA7", .complete, ""),
        ("7KQ4 2M9X PA7", "RR-7KQ4-2M9X-PA7", .complete, ""),
        ("7KQ42M9XPA8", "RR-7KQ4-2M9X-PA8", .typo, ""),
        ("7KQ42M9XAP7", "RR-7KQ4-2M9X-AP7", .typo, ""),
        ("7KQ4 0O1IL 2M9XPA7", "RR-7KQ4-2M9X-PA7", .complete, "0O1IL"),
        ("7KQ42M9XPA7ZZ", "RR-7KQ4-2M9X-PA7", .complete, ""),
        ("RR-RR7K", "RR-RR7K", .partial, ""),
        ("RR", "", .empty, ""),
        ("RRGM", "RR-GM", .partial, ""),
        ("RRGMYKV3XVA", "RR-GMYK-V3XV-A", .partial, ""),
        ("7k#q4", "RR-7KQ4", .partial, "#"),
    ]

    @Test(arguments: vectors.indices)
    func vector(_ i: Int) {
        let (input, display, state, rejected) = Self.vectors[i]
        let t = C.typing(input)
        #expect(t.display == display, "display of '\(input)'")
        #expect(t.state == state, "state of '\(input)'")
        #expect(t.rejected == rejected, "rejected of '\(input)'")
    }

    @Test func everyCompleteDisplayParsesToTheSameCode() {
        for _ in 0..<50 {
            let code = C.generate()
            let t = C.typing(code.lowercased())
            #expect(t.state == .complete)
            #expect(t.display == code)
        }
    }

    @Test func hashesAreCachedPerCode() async {
        let cache = ClaimHashes()
        #expect(cache.get("RR-7KQ4-2M9X-PA7") == nil)
        let h = await cache.hash("RR-7KQ4-2M9X-PA7")
        #expect(h == "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c")
        #expect(cache.get("RR-7KQ4-2M9X-PA7") == h)
        #expect(await cache.hash("not a code") == nil)
    }
}

/// Keystroke replay of the ENTER CODE field: each key is appended ("\u{8}" deletes the last character) and the field
/// becomes `fieldText` of the result, as ClaimView does. The same vectors as the Kotlin twin's `ClaimTypingReplayTest`.
struct ClaimTypingReplayTests {
    typealias C = Stats.ClaimCode
    static let del = "\u{8}"

    static func k(_ s: String) -> [String] { s.map { String($0) } }

    static let complete: [(String, [String])] = [
        ("typed key by key with dashes", k("RR-GMYK-V3XV-A63")),
        ("no dashes", k("RRGMYKV3XVA63")),
        ("lower case", k("rr-gmyk-v3xv-a63")),
        ("spaces", k("RR GMYK V3XV A63")),
        ("no prefix", k("GMYKV3XVA63")),
        ("no prefix, spaces", k("gmyk v3xv a63")),
        ("pasted whole", ["RR-GMYK-V3XV-A63"]),
        ("pasted without prefix", ["GMYK-V3XV-A63"]),
        ("edited after a deletion", k("RR-GMYK-V3XV-A64") + [del, "3"]),
        ("deleted back into the prefix", k("RR-G") + [del, del, del, del] + k("RR-GMYK-V3XV-A63")),
        ("fixed a wrong middle character", k("RR-GMYK-V3XW") + [del, del] + k("XV-A63")),
    ]

    static func replay(_ keys: [String]) -> String {
        var field = ""
        for (i, key) in keys.enumerated() {
            let edited = key == del ? String(field.dropLast()) : field + key
            field = C.fieldText(edited)
            if i < keys.count - 1, !keys.contains(del) {
                #expect(C.typing(field).state != .typo, "typo shown early at '\(field)' (keys \(keys))")
            }
        }
        return field
    }

    @Test(arguments: complete.indices)
    func replayVector(_ i: Int) {
        let (name, keys) = Self.complete[i]
        let t = C.typing(Self.replay(keys))
        #expect(t.state == .complete, "\(name)")
        #expect(t.display == "RR-GMYK-V3XV-A63", "\(name)")
    }

    @Test func aRealTypoStillShows() {
        #expect(C.typing(Self.replay(Self.k("RR-GMYK-V3XV-6A3"))).state == .typo)
    }
}
