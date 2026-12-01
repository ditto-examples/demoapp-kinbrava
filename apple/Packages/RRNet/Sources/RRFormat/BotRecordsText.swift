import Foundation

/// The words of the host's REMOVE BOT-ONLY RECORDS row, its confirm dialog and its result (System Configuration → PRIZES).
/// Pure text, so it is tested without Ditto. No player labels: only counts.
public enum BotRecordsText {
    public static let title = "REMOVE BOT-ONLY RECORDS"
    public static let dialogTitle = "Remove bot-only records?"
    public static let notReady = "Not ready yet"
    public static let noneFound = "No bot-only records"
    /// The two limits of the action (spec "Remove action").
    public static let limits = "Devices that are offline get this when they next sync. "
        + "A device that was offline for more than 7 days can bring a record back; run this again if one returns."
    public static let failureNote = "Some records could not be removed. Run it again."

    private static func raidText(_ n: Int) -> String { n == 1 ? "1 raid" : "\(n) raids" }
    private static func matchText(_ n: Int, about: Bool = false) -> String {
        (about ? "about " : "") + (n == 1 ? "1 Arena match" : "\(n) Arena matches")
    }

    /// "5 raids and 2 Arena matches", "5 raids", "1 Arena match"; nil when both are zero.
    public static func counts(raids: Int, arenaMatches: Int, aboutMatches: Bool = false) -> String? {
        switch (raids > 0, arenaMatches > 0) {
        case (true, true): return "\(raidText(raids)) and \(matchText(arenaMatches, about: aboutMatches))"
        case (true, false): return raidText(raids)
        case (false, true): return matchText(arenaMatches, about: aboutMatches)
        case (false, false): return nil
        }
    }

    /// The row's detail line. nil counts: the stats rules are not running yet.
    public static func rowDetail(raids: Int?, arenaMatches: Int?) -> String {
        guard let raids, let arenaMatches else { return notReady }
        guard let c = counts(raids: raids, arenaMatches: arenaMatches) else { return noneFound }
        return "\(c) played only by bots"
    }

    /// The confirm dialog's message for a non-empty find.
    public static func confirmMessage(raids: Int, arenaMatches: Int) -> String {
        let c = counts(raids: raids, arenaMatches: arenaMatches) ?? "no records"
        return "This removes \(c) played only by bots from every device. \(limits)"
    }

    /// What to say after a removal: what Ditto removed, and a re-run hint when a delete failed.
    public static func result(_ report: Stats.RemovalReport) -> String {
        let removed = counts(raids: report.raids, arenaMatches: report.arenaMatches, aboutMatches: arenaCountIsApproximate(report))
        let head = removed.map { "Removed \($0)." } ?? "Nothing was removed."
        return report.failure == nil ? head : "\(head) \(failureNote)"
    }

    /// True only when Ditto removed Arena documents whose ids could not be read (the Arena count is then Ditto's, rounded up).
    public static func arenaCountIsApproximate(_ report: Stats.RemovalReport) -> Bool {
        report.rawArenaResults != report.arenaResults.count
    }

    /// The log line for an `RR_REMOVE_BOT_RECORDS` value that is not `1` or `list` (matching is exact and case-sensitive).
    public static func unknownSwitch(_ value: String) -> String {
        "RR_REMOVE_BOT_RECORDS value \"\(value)\" is not understood (use 1 or list); nothing was removed"
    }

    // MARK: Dry run (RR_REMOVE_BOT_RECORDS=list): developer log lines, nothing removed.

    /// The counts line of a dry run.
    public static func dryRunCounts(raids: Int, arenaMatches: Int) -> String {
        guard let c = counts(raids: raids, arenaMatches: arenaMatches) else { return "would remove nothing: no bot-only records" }
        return "would remove \(c) (nothing removed)"
    }

    private static func time(_ ms: Int64) -> String {
        ISO8601DateFormatter().string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    /// One line to recognise a raid by: ids, start time, event, table, difficulty and each player with the bot mark.
    public static func raidLine(hostCode: String, runId: String, startedAtMs: Int64, eventName: String?, tableLabel: String,
                                difficulty: String, players: [(name: String, isBot: Bool)]) -> String {
        let who = players.isEmpty ? "(none)" : players.map { $0.isBot ? "\($0.name) (bot)" : "\($0.name) (HUMAN)" }.joined(separator: ", ")
        return "raid \(hostCode)/\(runId) started \(time(startedAtMs)) event \(eventName ?? "(none)") "
            + "table \(tableLabel.isEmpty ? "(none)" : tableLabel) \(difficulty); players: \(who)"
    }

    /// One line to recognise an Arena match by.
    public static func arenaLine(matchId: String, heroNames: [String], playedAtMs: Int64, eventName: String?) -> String {
        "arena \(matchId) played \(time(playedAtMs)) event \(eventName ?? "(none)"); heroes: \(heroNames.joined(separator: ", "))"
    }
}
