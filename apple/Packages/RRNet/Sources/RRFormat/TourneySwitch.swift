import Foundation

/// The PvP Tournament test switches, parsed. Switches win for one launch and are never saved (AGENTS.md).
///
/// - `RR_TOURNEY=1v1|2v2` (host, `host(_:)`): PVP TOURNAMENT mode and OPEN REGISTRATION in that format at launch (the
///   host re-adopts an open registration instead; phase 7: the 2V2 choice is open to everyone, this only opens one). `cancel`: once the
///   saved registration is resolved, CANCEL the open one (as the button) and stay in RAID, so a lab host nobody can tap
///   is left with nothing open. Exact words only.
/// - `RR_TOURNEY_REMOVE=<playerId>[,<playerId>…]` (host, `removals(_:)`): REMOVE those entries from the open
///   registration at launch (as the button; test bots are `bot-<deviceCode>-<n>`). Before a `cancel`.
/// - `RR_TOURNEY=register|create|solo|join:CODE` (phone, `phone(_:)`): what the phone does on the Tournament screen at
///   launch. The join code is upper-cased and trimmed here; whether it is a valid code is the shared rule's call
///   (`Registration.joinCheck`), so a typo reaches the same line a person would see.
/// - `RR_TOURNEY_BOTS=<n>|<class>,<class>+<class>,…` (host, `bots(_:classes:)`): test entries the host writes into its
///   open registration. A number gives that many solos in class order (starting again after the last class, at most
///   `maxBots`); a list gives one bot per class id, and `a+b` one prebuilt team of two (2v2; in 1v1 both are solos).
///   Class ids are matched case-insensitively against `classes`; an unknown one is dropped (a team with one unknown member
///   keeps the other as a solo), and a "team" of more than two is dropped whole.
/// - `RR_TOURNEY_START=1` (host, `start(_:)`): press START TOURNAMENT once the bracket is full (waits up to 10 s).
/// - `RR_TOURNEY_ADVANCE=<n>|all[:bots]` (host, `advance(_:)`): record the next test results of the running tournament.
/// - `RR_TOURNEY_PLAY=auto` (host, `play(_:)`, phase 4): press NEXT MATCH whenever it shows and START MATCH once every
///   seat is ready, through the whole tournament (after `RR_TOURNEY_START` / `RR_TOURNEY_ADVANCE`; `RR_TOURNEY=cancel`
///   in the same launch wins and it does nothing).
/// - `RR_TOURNEY_WATCH_CAP=<n>` (host, `watchCap(_:)`, phase 5): the spectator cap for this launch, 0…40 (0 answers
///   every WATCH "full"; it does not turn watching off). Given, it also holds on a table switched to Bluetooth only.
/// - `RR_TOURNEY_WATCH=1` (phone, `watch(_:)`, phase 5): press WATCH whenever it shows, so a phone nobody can tap watches
///   in a lab run (Decision 11).
/// - Phase 6 (host only, plan Decision 9; a bad value is logged and ignored):
///   - `RR_TOURNEY_NOSHOW=<seconds>` (`noShowMs(_:)`, 5–600): the no-show hint clock;
///   - `RR_TOURNEY_FORFEIT=auto` (`forfeit(_:)`): press FORFEIT for a seat when its clock runs out;
///   - `RR_TOURNEY_RESTART=<seconds>` (`restartMs(_:)`, 1–600): press RESTART MATCH once, that long into the first live match;
///   - `RR_TOURNEY_CORRECT=<matchId>:a|b|again` (`correct(_:)`): one CHANGE RESULT once the document loads;
///   - `RR_TOURNEY=resume` (`host(_:)` `.resume`): press RESUME once the RESUME card shows (a relaunch found its saved
///     tournament running). `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY=auto`, `RR_TOURNEY_FORFEIT`, `RR_TOURNEY_RESTART` and
///     `RR_TOURNEY_CORRECT` imply it (`impliesResume(env:)`); `RR_TOURNEY=cancel` wins over all of them.
public enum TourneySwitch {
    public enum Host: Equatable { case oneVOne, twoVTwo, cancel, resume }
    public enum Phone: Equatable { case register, create, solo, join(String) }

    /// One test entry, or two (a prebuilt team, `team` true) that share a fresh team code.
    public struct BotSpec: Equatable {
        public var classes: [String]
        public var team: Bool
        public init(classes: [String], team: Bool) { self.classes = classes; self.team = team }
    }

    /// The most bots one number writes: past the 32 limit, so the waiting list can be tested, and no further.
    public static let maxBots = 40

    public static func host(_ value: String?) -> Host? {
        switch value {
        case "1v1": .oneVOne
        case "2v2": .twoVTwo
        case "cancel": .cancel
        case "resume": .resume
        default: nil
        }
    }

    /// The player ids of `RR_TOURNEY_REMOVE`, trimmed, in order, each once; empty parts are dropped.
    public static func removals(_ value: String?) -> [String] {
        var seen = Set<String>()
        return (value ?? "").split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    /// nil for anything else, and for `join:` with no code.
    public static func phone(_ value: String?) -> Phone? {
        guard let value else { return nil }
        switch value {
        case "register": return .register
        case "create": return .create
        case "solo": return .solo
        default:
            guard value.hasPrefix("join:") else { return nil }
            let code = value.dropFirst("join:".count).trimmingCharacters(in: .whitespaces).uppercased()
            return code.isEmpty ? nil : .join(code)
        }
    }

    /// `RR_TOURNEY_ADVANCE=<n>|all[:bots]` (host, phase 3): record the next `count` test results (-1 = all) in play order;
    /// `botsWin` makes a team of bots beat a team with a person (otherwise the reverse; a seeded coin between equals).
    public struct Advance: Equatable, Sendable {
        public var count: Int
        public var botsWin: Bool
        public init(count: Int, botsWin: Bool) { self.count = count; self.botsWin = botsWin }
    }

    /// nil for anything but a positive number or `all`, each optionally followed by `:bots`.
    public static func advance(_ value: String?) -> Advance? {
        guard let value else { return nil }
        var word = Substring(value)
        var botsWin = false
        if word.hasSuffix(":bots") {
            word = word.dropLast(":bots".count)
            botsWin = true
        }
        if word == "all" { return Advance(count: -1, botsWin: botsWin) }
        guard let n = Int(word), n > 0 else { return nil }
        return Advance(count: n, botsWin: botsWin)
    }

    /// Task 8 Bug 2: whether every entry `RR_TOURNEY_REMOVE` removed is gone from the board's `listed` player ids, so
    /// `RR_TOURNEY_START` in the same launch freezes the list after the removal, not before it landed.
    public static func removalsLanded(_ removed: [String], listed: [String]) -> Bool {
        Set(removed).isDisjoint(with: listed)
    }

    /// `RR_TOURNEY_START=1` (host, phase 3): press START once the bracket is full. Only the exact word `1`.
    public static func start(_ value: String?) -> Bool { value == "1" }

    /// `RR_TOURNEY_PLAY=auto` (host, phase 4): play the running tournament's matches with no taps. Only the exact word `auto`.
    public static func play(_ value: String?) -> Bool { value == "auto" }

    /// `RR_TOURNEY_WATCH_CAP=<n>` (host, phase 5): how many phones may watch at once (`TourneyMatchCore.watchCap`), 0…40;
    /// 0 answers every WATCH "full" (it does not turn watching off). nil for anything else (the host logs it and keeps the default).
    public static func watchCap(_ value: String?) -> Int? {
        guard let value, let n = Int(value), (0...maxWatchCap).contains(n) else { return nil }
        return n
    }

    /// `RR_TOURNEY_WATCH=1` (phone, phase 5): press WATCH whenever it shows. Only the exact word `1`.
    public static func watch(_ value: String?) -> Bool { value == "1" }

    /// The most spectators `RR_TOURNEY_WATCH_CAP` allows.
    public static let maxWatchCap = 40

    /// `RR_TOURNEY_NOSHOW=<seconds>` (phase 6): the no-show clock in ms, for 5…600 whole seconds; nil for anything else.
    public static func noShowMs(_ value: String?) -> Int64? { seconds(value, in: 5...600) }

    /// `RR_TOURNEY_FORFEIT=auto` (phase 6): only the exact word `auto`.
    public static func forfeit(_ value: String?) -> Bool { value == "auto" }

    /// `RR_TOURNEY_RESTART=<seconds>` (phase 6): how long into the first live match RESTART MATCH is pressed, in ms, for
    /// 1…600 whole seconds; nil for anything else.
    public static func restartMs(_ value: String?) -> Int64? { seconds(value, in: 1...600) }

    /// `RR_TOURNEY_CORRECT=<matchId>:a|b|again` (phase 6): which match, and side A (0), side B (1) or PLAY AGAIN (nil).
    public struct Correct: Equatable, Sendable {
        public var matchID: String
        /// The winning side (a team in both formats); nil = PLAY AGAIN.
        public var team: Int?
        public init(matchID: String, team: Int?) { self.matchID = matchID; self.team = team }
    }

    /// nil unless exactly `<matchId>:a|b|again`, the match id non-empty with no spaces or colons.
    public static func correct(_ value: String?) -> Correct? {
        let parts = (value ?? "").split(separator: ":", omittingEmptySubsequences: false)
        guard parts.count == 2, !parts[0].isEmpty, !parts[0].contains(where: \.isWhitespace) else { return nil }
        let slot: Int?
        switch parts[1] {
        case "a": slot = 0
        case "b": slot = 1
        case "again": slot = nil
        default: return nil
        }
        return Correct(matchID: String(parts[0]), team: slot)
    }

    /// The switches in `env` that press RESUME once the card shows (phase 6, Decision 9), named for the log line in a
    /// fixed order: `RR_TOURNEY=resume`, then each valid `RR_TOURNEY_ADVANCE`, `RR_TOURNEY_PLAY` (`auto`),
    /// `RR_TOURNEY_FORFEIT` (`auto`), `RR_TOURNEY_RESTART`, `RR_TOURNEY_CORRECT`. A bad value is ignored (it implies
    /// nothing). Listed whether or not `RR_TOURNEY=cancel` wins (`impliesResume`).
    public static func resumeSwitches(env: [String: String]) -> [String] {
        var names: [String] = []
        if host(env["RR_TOURNEY"]) == .resume { names.append("RR_TOURNEY=resume") }
        if advance(env["RR_TOURNEY_ADVANCE"]) != nil { names.append("RR_TOURNEY_ADVANCE") }
        if play(env["RR_TOURNEY_PLAY"]) { names.append("RR_TOURNEY_PLAY") }
        if forfeit(env["RR_TOURNEY_FORFEIT"]) { names.append("RR_TOURNEY_FORFEIT") }
        if restartMs(env["RR_TOURNEY_RESTART"]) != nil { names.append("RR_TOURNEY_RESTART") }
        if correct(env["RR_TOURNEY_CORRECT"]) != nil { names.append("RR_TOURNEY_CORRECT") }
        return names
    }

    /// Whether this launch presses RESUME once the card shows: a switch in `resumeSwitches`, and not `RR_TOURNEY=cancel`
    /// (cancel wins, as it does over the other switches).
    public static func impliesResume(env: [String: String]) -> Bool {
        host(env["RR_TOURNEY"]) != .cancel && !resumeSwitches(env: env).isEmpty
    }

    /// Where the launch's implied RESUME stands for the switches after it (phase 6): `.resume` until RESUME's host
    /// document has landed (the tournament is served), `.reset` while the document still shows a `live` match (the
    /// relaunch reset to `called` hasn't landed or hasn't been read back), `.settled` once neither. The switches run only
    /// when `.settled`, so `RR_TOURNEY_ADVANCE` / `_CORRECT` / `_RESTART` never compute from the stale live match.
    public enum ResumeWait: Sendable, Equatable { case resume, reset, settled }

    public static func resumeWait(served: Bool, liveInDocument: Bool) -> ResumeWait {
        !served ? .resume : liveInDocument ? .reset : .settled
    }

    /// `RR_TOURNEY_SLOW_WRITES=<ms>` (host, Task 6): each staff and RESUME document write is held this long before it goes to Ditto, so the
    /// "Saving the result…" / "Still saving…" state and the greyed buttons can be seen. Whole ms, 0…30000 (digits only);
    /// nil for anything else (the host logs it and writes at full speed).
    public static func slowWritesMs(_ value: String?) -> Int64? {
        guard let value, !value.isEmpty, value.count <= 5, value.allSatisfy(\.isASCII), value.allSatisfy(\.isNumber),
              let n = Int64(value), (0...maxSlowWritesMs).contains(n) else { return nil }
        return n
    }

    /// The usual launch wait (80 × 250 ms).
    public static let resumeBaseWaitMs: Int64 = 20_000

    /// How long the launch waits for an implied RESUME and its live-match reset to land and be read back (final fix
    /// wave, lab run): the usual 20 s plus `RR_TOURNEY_SLOW_WRITES`'s hold of each of RESUME's two writes (the host
    /// document, then the reset), so `RR_TOURNEY_SLOW_WRITES=16000 RR_TOURNEY_CORRECT=…` on a relaunch over a live match
    /// doesn't run the CHANGE on the stale live match.
    public static func resumeWaitMs(slowWritesMs: Int64) -> Int64 {
        resumeBaseWaitMs + 2 * max(0, slowWritesMs)
    }

    /// The longest `RR_TOURNEY_SLOW_WRITES` delay.
    public static let maxSlowWritesMs: Int64 = 30_000

    /// The name of the `n`th `RR_TOURNEY_BOTS` bot (1-based; Decision 10): "Bot " and the Raid's bot names in turn, then
    /// the same names numbered ("Bot Mira 2"), so no two bots in one tournament share a name. "Bot n" with no names.
    public static func botName(_ n: Int, names: [String]) -> String {
        guard !names.isEmpty else { return "Bot \(n)" }
        let i = max(n - 1, 0)
        let round = i / names.count
        return "Bot \(names[i % names.count])" + (round == 0 ? "" : " \(round + 1)")
    }

    /// Whole seconds in `range` (digits only), as ms.
    private static func seconds(_ value: String?, in range: ClosedRange<Int>) -> Int64? {
        guard let value, !value.isEmpty, value.allSatisfy(\.isASCII), value.allSatisfy(\.isNumber), let n = Int(value),
              range.contains(n) else { return nil }
        return Int64(n) * 1_000
    }

    public static func bots(_ value: String?, classes: [String]) -> [BotSpec] {
        let value = (value ?? "").trimmingCharacters(in: .whitespaces)
        guard !value.isEmpty, !classes.isEmpty else { return [] }
        if let n = Int(value) {
            return (0..<min(max(n, 0), maxBots)).map { BotSpec(classes: [classes[$0 % classes.count]], team: false) }
        }
        let known = Dictionary(classes.map { ($0.lowercased(), $0) }, uniquingKeysWith: { first, _ in first })
        return value.split(separator: ",").compactMap { part -> BotSpec? in
            let members = part.split(separator: "+").map { $0.trimmingCharacters(in: .whitespaces).lowercased() }
            guard members.count <= 2 else { return nil }
            let found = members.compactMap { known[$0] }
            switch found.count {
            case 0: return nil
            case 1: return BotSpec(classes: found, team: false)
            default: return BotSpec(classes: found, team: true)
            }
        }
    }
}
