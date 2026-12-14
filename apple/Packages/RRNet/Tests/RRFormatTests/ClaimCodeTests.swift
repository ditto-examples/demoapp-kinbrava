import Testing
import RRFormat

/// Claim codes: the same vectors as the Kotlin twin's `ClaimCodeTest` (android/core/…/stats). Change both together.
private typealias ClaimCode = Stats.ClaimCode

struct ClaimCodeTests {
    /// Code → hex of SHA-256 iterated 50,000 times over "runeraid-claim-v1:" + the 11-character body.
    static let vectors: [(String, String)] = [
        ("RR-7KQ4-2M9X-PA7", "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c"),
        ("RR-2222-2222-222", "f34d456251cab4734968161c4ee1d654b92b27e3dad35be6b7bea0bbc44c1f82"),
        ("RR-ZZZZ-ZZZZ-ZZ7", "4ec0ebb2d61da094c4c994548ba2aaab2e36768597060dcc6e2c0a2c64556ba7"),
        ("RR-ABCD-EFGH-JKS", "0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7"),
        ("RR-HJKM-NPQR-STN", "39f3e94fc5a176e190be0c5a53350f9ce42984506a79def9e0308b87bc28ca44"),
    ]

    private static func body(_ code: String) -> [Character] { Array(code.filter { $0 != "-" }.dropFirst(2)) }

    @Test func theAlphabetHasNoLookAlikes() {
        #expect(ClaimCode.alphabet == "23456789ABCDEFGHJKMNPQRSTUVWXYZ")
        #expect(ClaimCode.alphabet.count == 31)
        for c in "0O1IL" { #expect(!ClaimCode.alphabet.contains(c)) }
    }

    @Test func checkCharactersMatchTheVectors() {
        #expect(ClaimCode.checkCharacter("7KQ42M9XPA") == "7")
        #expect(ClaimCode.checkCharacter("2222222222") == "2")
        #expect(ClaimCode.checkCharacter("ZZZZZZZZZZ") == "7")
        #expect(ClaimCode.checkCharacter("ABCDEFGHJK") == "S")
        #expect(ClaimCode.checkCharacter("HJKMNPQRST") == "N")
        #expect(ClaimCode.checkCharacter("RR23456789") == "Z")
        #expect(ClaimCode.checkCharacter("7KQ42M9XP") == nil)
        #expect(ClaimCode.checkCharacter("7KQ42M9XP0") == nil)
    }

    @Test func hashesMatchTheCrossPlatformVectors() {
        for (code, hex) in Self.vectors { #expect(ClaimCode.digest(of: code) == hex, "\(code)") }
    }

    @Test func theHashIgnoresHowTheCodeWasTyped() {
        let hex = Self.vectors[0].1
        for typed in ["RR-7KQ4-2M9X-PA7", "rr-7kq4-2m9x-pa7", " RR 7KQ4 2M9X PA7 ", "RR7KQ42M9XPA7", "7KQ42M9XPA7", "7kq4-2m9x-pa7", "RR–7KQ4–2M9X–PA7", "rr_7kq4.2m9x.pa7", "RR\t7KQ4\u{00A0}2M9X\nPA7"] {
            #expect(ClaimCode.digest(of: typed) == hex, "\(typed)")
        }
    }

    @Test func parseGivesTheDisplayForm() {
        #expect(ClaimCode.parse("7kq42m9xpa7") == "RR-7KQ4-2M9X-PA7")
        #expect(ClaimCode.parse("rr 7kq4 2m9x pa7") == "RR-7KQ4-2M9X-PA7")
        // A body that itself starts with RR is kept when typed without the prefix.
        #expect(ClaimCode.parse("RR23456789Z") == "RR-RR23-4567-89Z")
        #expect(ClaimCode.parse("RRRR23456789Z") == "RR-RR23-4567-89Z")
    }

    @Test func everySingleTypoIsRejected() {
        for (code, _) in Self.vectors {
            let body = Self.body(code)
            for i in body.indices {
                for c in ClaimCode.alphabet where c != body[i] {
                    var typo = body; typo[i] = c
                    #expect(ClaimCode.parse(String(typo)) == nil, "\(String(typo)) from \(code)")
                }
            }
        }
    }

    @Test func everyAdjacentSwapIsRejected() {
        for (code, _) in Self.vectors {
            let body = Self.body(code)
            for i in 0..<(body.count - 1) where body[i] != body[i + 1] {
                var swapped = body; swapped.swapAt(i, i + 1)
                #expect(ClaimCode.parse(String(swapped)) == nil, "\(String(swapped)) from \(code)")
            }
        }
    }

    @Test func junkIsRejected() {
        for s in ["", "RR", "RR-7KQ4-2M9X", "RR-7KQ4-2M9X-PA75", "RR-7KQ4-2M9X-PA", "RR-7KQ0-2M9X-PA7", "RR-7KQ4-2M9X-PAO", "XX-7KQ4-2M9X-PA7", "hello world", "RR-7KQ4-2M9X-PA7-RR", "RR-7KQ4-2S"] {
            #expect(ClaimCode.parse(s) == nil, "\(s)")
            #expect(ClaimCode.digest(of: s) == nil, "\(s)")
            #expect(!ClaimCode.isValid(s), "\(s)")
        }
        #expect(ClaimCode.isValid("rr-7kq4-2m9x-pa7"))
    }

    @Test func codesFromBytesUseRejectionSampling() {
        #expect(ClaimCode.fromRandomBytes(Array(0..<10)) == "RR-2345-6789-AB3")
        #expect(ClaimCode.fromRandomBytes([248, 255, 30, 31, 61, 62, 247, 100, 0, 1, 2, 3, 250, 4]) == "RR-Z2Z2-Z923-458")
        #expect(ClaimCode.fromRandomBytes([UInt8](repeating: 250, count: 9) + [UInt8](repeating: 1, count: 9)) == nil)
    }

    @Test func generatedCodesAreValidAndDiffer() throws {
        let codes = (1...200).map { _ in ClaimCode.generate() }
        let pattern = try Regex("^RR-[\(ClaimCode.alphabet)]{4}-[\(ClaimCode.alphabet)]{4}-[\(ClaimCode.alphabet)]{3}$")
        for code in codes {
            #expect(code.wholeMatch(of: pattern) != nil, "\(code)")
            #expect(ClaimCode.parse(code) == code)
        }
        #expect(Set(codes).count == 200)
    }

    @Test func theOldSixCharacterFormIsRejected() {
        #expect(ClaimCode.parse("RR-7KQ4-2S") == nil)
        #expect(ClaimCode.bodyLength == 11)
        #expect(ClaimCode.hashRounds == 50_000)
    }

    /// The hash cost (printed for the report; the bound is loose so a slow machine or a debug build doesn't flake).
    @Test func hashingIsQuickEnough() {
        for _ in 0..<3 { _ = ClaimCode.digest(of: Self.vectors[0].0) }
        let clock = ContinuousClock()
        let runs = 10
        let elapsed = clock.measure { for i in 0..<runs { _ = ClaimCode.digest(of: Self.vectors[i % Self.vectors.count].0) } }
        let perHash = elapsed / runs
        print("Stats.ClaimCode.digest(of:): \(perHash) per hash (\(ClaimCode.hashRounds) SHA-256 rounds)")
        #expect(perHash < .milliseconds(500))
    }
}
