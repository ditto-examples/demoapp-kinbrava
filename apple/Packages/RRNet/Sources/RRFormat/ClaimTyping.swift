import Foundation
import RRClaims

extension Stats.ClaimCode {
    /// How far a code being typed has got (the host's ENTER CODE field).
    public enum TypingState: Sendable { case empty, partial, complete, typo }

    /// A code as it's being typed: `body` the alphabet characters so far (at most eleven), `display` them grouped like
    /// the printed code (`RR-7KQ4-2M`), `state`, and the characters that are never in a code (`rejected`: 0 O 1 I L,
    /// other symbols), which are left out rather than guessed. A leading `RR` is the prefix, unless the input is exactly
    /// eleven characters that pass the check on their own (a body that starts with RR). Twin of the Kotlin `ClaimCode.typing` (same vectors).
    public struct Typing: Equatable, Sendable {
        public let body: String
        public let display: String
        public let state: TypingState
        public let rejected: String
    }


    /// What the ENTER CODE field holds after an edit (the screens call it on every change): what was typed, in upper
    /// case, never regrouped. Regrouping on every key (adding "RR-") pushed a typed "RR" into the body; the grouped
    /// reading is shown next to the field instead (`Typing.display`). Twin of the Kotlin `ClaimCode.fieldText`.
    public static func fieldText(_ input: String) -> String { String(input.uppercased().prefix(fieldMax)) }

    /// Longest field text: a code with a space between every character still fits.
    public static let fieldMax = 32

    public static func typing(_ input: String) -> Typing {
        let upper = input.uppercased()
        var out = rr_claim_typed()
        var rejected = [CChar](repeating: 0, count: upper.utf8.count + 1)
        let capacity = Int32(clamping: rejected.count)
        rr_claim_typing(upper, Int32(clamping: upper.utf8.count), &out, &rejected, capacity)
        let body = withUnsafeBytes(of: out.body) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        let display = withUnsafeBytes(of: out.display) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        let states: [TypingState] = [.empty, .partial, .complete, .typo]
        return Typing(body: body, display: display, state: states[Int(out.state)], rejected: String(cString: rejected))
    }
}

/// Claim-code hashes already worked out in this process (code → hash), so a results screen or MY CODES doesn't hash the
/// same code twice (50,000 SHA-256 rounds each). Thread-safe.
public final class ClaimHashes: @unchecked Sendable {
    public static let shared = ClaimHashes()
    private let lock = NSLock()
    private var hashes: [String: String] = [:]

    public init() {}

    public func get(_ code: String) -> String? { lock.withLock { hashes[code] } }
    public func put(_ code: String, _ hash: String) { lock.withLock { hashes[code] = hash } }

    /// The hash of `code`, worked out off the calling thread on first use.
    public func hash(_ code: String) async -> String? {
        if let h = get(code) { return h }
        let h = await Task.detached(priority: .userInitiated) { Stats.ClaimCode.digest(of: code) }.value
        if let h { put(code, h) }
        return h
    }
}
