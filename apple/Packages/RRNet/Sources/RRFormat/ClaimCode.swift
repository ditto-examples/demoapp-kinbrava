import CryptoKit
import Foundation
import Security

extension Stats {
    /// Prize claim codes, e.g. `RR-7KQ4-2M9X-PA7`: ten random characters and one check character from a 31-character
    /// alphabet with no look-alikes (no 0, O, 1, I or L): 31¹⁰ ≈ 8.2 × 10¹⁴ codes. The phone makes the code with a
    /// secure random source and keeps it; synced records hold only `digest(of:)` (SHA-256 iterated `hashRounds` times
    /// over the salted body), so a code can't practically be recovered from Ditto data. The host hashes what it scans
    /// or types and looks the hash up.
    ///
    /// Check character: with v₁…v₁₁ the alphabet positions of the eleven body characters, Σ i·vᵢ ≡ 0 (mod 31), so every
    /// single wrong character and every swap of two neighbouring characters fails the check.
    ///
    /// The Kotlin twin is `ClaimCode` in shared/…/stats (Android, and the rules the apps share); both are tested
    /// against the same vectors (`ClaimCodeTest.kt`, `ClaimCodeTests.swift`). Change both together.
    public enum ClaimCode {
        public static let alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        public static let prefix = "RR"
        /// Prepended to the 11-character body before hashing. Changing it orphans every code already handed out.
        public static let salt = "runeraid-claim-v1:"
        public static let randomLength = 10
        public static let bodyLength = 11
        /// SHA-256 applications in `digest(of:)`: h₁ = SHA-256(UTF-8(salt + body)), hₙ₊₁ = SHA-256(hₙ) over the 32 raw
        /// bytes; the output is hex(h₅₀₀₀₀). Changing it orphans every code already handed out.
        public static let hashRounds = 50_000

        private static let base = 31
        /// The inverse of the check character's weight (11) mod 31: 11 × 17 = 187 = 6 × 31 + 1.
        private static let inverseOfEleven = 17
        /// Characters dropped from typed input (same list as the Kotlin twin).
        private static let separators: Set<Character> = ["-", "\u{2010}", "\u{2011}", "\u{2012}", "\u{2013}", "\u{2014}", "_", ".", "\u{00B7}"]
        private static let letters = Array(alphabet)

        /// A new code from the system's secure random source (`SecRandomCopyBytes`), in display form.
        public static func generate() -> String {
            while true {
                var bytes = [UInt8](repeating: 0, count: 24)
                let status = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
                precondition(status == errSecSuccess, "SecRandomCopyBytes failed: \(status)")
                if let code = fromRandomBytes(bytes) { return code }
            }
        }

        /// A code from random bytes (bytes 248–255 are skipped so every character is equally likely), or nil if fewer
        /// than ten bytes were usable.
        public static func fromRandomBytes(_ bytes: [UInt8]) -> String? {
            var chars: [Character] = []
            for b in bytes where Int(b) < base * 8 {
                chars.append(letters[Int(b) % base])
                if chars.count == randomLength { break }
            }
            guard chars.count == randomLength, let check = checkCharacter(String(chars)) else { return nil }
            return display(String(chars) + check)
        }

        /// The check character for ten alphabet characters, or nil.
        public static func checkCharacter(_ random: String) -> String? {
            guard random.count == randomLength, let values = values(random) else { return nil }
            let sum = values.enumerated().reduce(0) { $0 + ($1.offset + 1) * $1.element } % base
            return String(letters[(base - sum) % base * inverseOfEleven % base])
        }

        /// The 11-character body of a typed or scanned code (upper case, no separators, no prefix) if it's valid.
        public static func body(_ input: String) -> String? {
            var s = String(input.uppercased().filter { !$0.isWhitespace && !separators.contains($0) })
            if s.count == prefix.count + bodyLength && s.hasPrefix(prefix) { s = String(s.dropFirst(prefix.count)) }
            guard s.count == bodyLength, let values = values(s) else { return nil }
            let sum = values.enumerated().reduce(0) { $0 + ($1.offset + 1) * $1.element }
            return sum % base == 0 ? s : nil
        }

        /// The display form (`RR-7KQ4-2M9X-PA7`) of a valid code, or nil. Also the QR content.
        public static func parse(_ input: String) -> String? { body(input).map(display) }

        public static func isValid(_ input: String) -> Bool { body(input) != nil }

        /// What records store instead of the code: lower-case hex of SHA-256 iterated `hashRounds` times over UTF-8
        /// `salt + body`. Nil for an invalid code. The salt is fixed so a lookup is a direct hash; the rounds make
        /// guessing slow.
        public static func digest(of input: String) -> String? {
            guard let body = body(input) else { return nil }
            var h = SHA256.hash(data: Data((salt + body).utf8))
            for _ in 1..<hashRounds { h = h.withUnsafeBytes { SHA256.hash(data: $0) } }
            let hexDigits = Array("0123456789abcdef".utf8)
            var out: [UInt8] = []
            out.reserveCapacity(64)
            for b in h { out.append(hexDigits[Int(b >> 4)]); out.append(hexDigits[Int(b & 0xf)]) }
            return String(decoding: out, as: UTF8.self)
        }

        private static func values(_ s: String) -> [Int]? {
            var out: [Int] = []
            for c in s {
                guard let i = letters.firstIndex(of: c) else { return nil }
                out.append(i)
            }
            return out
        }

        private static func display(_ body: String) -> String {
            "\(prefix)-\(body.prefix(4))-\(body.dropFirst(4).prefix(4))-\(body.dropFirst(8))"
        }
    }
}
