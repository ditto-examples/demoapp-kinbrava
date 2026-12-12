import Foundation
import Security
import RRClaims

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
        public static let alphabet = String(cString: rr_claim_alphabet())
        public static let prefix = "RR"
        /// Prepended to the 11-character body before hashing. Changing it orphans every code already handed out.
        public static let salt = String(cString: rr_claim_salt())
        public static let randomLength = 10
        public static let bodyLength = 11
        /// SHA-256 applications in `digest(of:)`: h₁ = SHA-256(UTF-8(salt + body)), hₙ₊₁ = SHA-256(hₙ) over the 32 raw
        /// bytes; the output is hex(h₅₀₀₀₀). Changing it orphans every code already handed out.
        public static let hashRounds = Int(rr_claim_rounds())

        /// Characters dropped from typed input (same list as the Kotlin twin).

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
            var output = [CChar](repeating: 0, count: 17)
            guard rr_claim_draw(bytes, Int32(clamping: bytes.count), &output) != 0 else { return nil }
            return String(cString: output)
        }

        /// The check character for ten alphabet characters, or nil.
        public static func checkCharacter(_ random: String) -> String? {
            let check = rr_claim_check(random, Int32(clamping: random.utf8.count))
            return check == 0 ? nil : String(UnicodeScalar(UInt8(check)))
        }

        /// The 11-character body of a typed or scanned code (upper case, no separators, no prefix) if it's valid.
        public static func body(_ input: String) -> String? {
            let upper = input.uppercased()
            var output = [CChar](repeating: 0, count: 12)
            guard rr_claim_parse(upper, Int32(clamping: upper.utf8.count), &output) != 0 else { return nil }
            return String(cString: output)
        }

        /// The display form (`RR-7KQ4-2M9X-PA7`) of a valid code, or nil. Also the QR content.
        public static func parse(_ input: String) -> String? { body(input).map(display) }

        public static func isValid(_ input: String) -> Bool { body(input) != nil }

        /// What records store instead of the code: lower-case hex of SHA-256 iterated `hashRounds` times over UTF-8
        /// `salt + body`. Nil for an invalid code. The salt is fixed so a lookup is a direct hash; the rounds make
        /// guessing slow.
        public static func digest(of input: String) -> String? {
            let upper = input.uppercased()
            var output = [CChar](repeating: 0, count: 65)
            guard rr_claim_digest(upper, Int32(clamping: upper.utf8.count), &output) != 0 else { return nil }
            return String(cString: output)
        }

        private static func display(_ body: String) -> String {
            var output = [CChar](repeating: 0, count: 17)
            rr_claim_display(body, Int32(clamping: body.utf8.count), &output)
            return String(cString: output)
        }
    }
}
