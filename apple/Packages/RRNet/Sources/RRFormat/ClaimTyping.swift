import Foundation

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

    private static let typingSeparators: Set<Character> = ["-", "\u{2010}", "\u{2011}", "\u{2012}", "\u{2013}", "\u{2014}", "_", ".", "\u{00B7}"]

    /// What the ENTER CODE field holds after an edit (the screens call it on every change): what was typed, in upper
    /// case, never regrouped. Regrouping on every key (adding "RR-") pushed a typed "RR" into the body; the grouped
    /// reading is shown next to the field instead (`Typing.display`). Twin of the Kotlin `ClaimCode.fieldText`.
    public static func fieldText(_ input: String) -> String { String(input.uppercased().prefix(fieldMax)) }

    /// Longest field text: a code with a space between every character still fits.
    public static let fieldMax = 32

    public static func typing(_ input: String) -> Typing {
        let upper = input.uppercased().trimmingCharacters(in: .whitespacesAndNewlines)
        var prefixed = false
        if upper.count > prefix.count, upper.hasPrefix(prefix) {
            let next = upper[upper.index(upper.startIndex, offsetBy: prefix.count)]
            if next.isWhitespace || typingSeparators.contains(next) { prefixed = true }
        }
        var kept = ""
        var rejected = ""
        for c in prefixed ? String(upper.dropFirst(prefix.count)) : upper {
            if c.isWhitespace || typingSeparators.contains(c) { continue }
            if alphabet.contains(c) { kept.append(c) } else if !rejected.contains(c) { rejected.append(c) }
        }
        // A leading "RR" with no separator is the prefix unless the eleven characters make a valid code on their own
        // (a body can start with RR): so "RRGMYK…" typed key by key reads as RR-GMYK… and never shows a false typo.
        if !prefixed, kept.hasPrefix(prefix), !(kept.count == bodyLength && self.body(kept) != nil) { kept = String(kept.dropFirst(prefix.count)) }
        let body = String(kept.prefix(bodyLength))
        let state: TypingState = body.isEmpty ? .empty : (body.count < bodyLength ? .partial : (self.body(body) != nil ? .complete : .typo))
        let groups = [String(body.prefix(4)), String(body.dropFirst(4).prefix(4)), String(body.dropFirst(8))].filter { !$0.isEmpty }
        return Typing(body: body, display: body.isEmpty ? "" : ([prefix] + groups).joined(separator: "-"), state: state, rejected: rejected)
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
