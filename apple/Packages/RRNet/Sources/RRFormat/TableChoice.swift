/// Which `tables` document a phone joins for a join code, kept free of Ditto so it can be unit tested
/// (Kotlin twin: `TableChoice.kt`).
///
/// A host's document stays `open` after the host app stops, and each host device keeps its own document, so a
/// code can name a host that is gone: another device that once used the code, or the table a saved bot code points
/// at. A connect to a peer that isn't in the mesh fails at once with `Rejected(InvalidTarget)` ("Failed to find
/// next hop … NoRoute" in Ditto's log), and keeps failing for as long as the phone tries (SF-019).
///
/// The phone's `rr_ctrl` to its current host decides, not presence (Ditto drops a quit host from presence many seconds
/// late) and not the phase (`.connected` only clears on a switch or Leave):
/// - `rr_ctrl` open: keep the current host, never switch, even with no document for this code (NEW CODE).
/// - `rr_ctrl` closed: keep it for `holdMs` from the close (a flap, a host restart), then a host in presence other
///   than it wins (newest document). With no other host in presence it is kept, and the hub keeps reconnecting.
/// - Never connected (joining): a current host in presence is kept; else a host in presence, newest first; else
///   the current host if it still has a document; else the newest.
/// The hub closes a silent host's streams after 3 s, so a seated phone moves about 13 s after its host quits.
public enum TableChoice {
    /// One open `tables` document with the code being joined. `updatedAt` is the host's ISO 8601 string.
    public struct Candidate: Equatable, Sendable {
        public let host: String
        public let updatedAt: String
        public init(host: String, updatedAt: String) { self.host = host; self.updatedAt = updatedAt }
    }

    /// How long the current host is kept after its `rr_ctrl` closed (longer than a Bluetooth flap or a quick restart).
    public static let holdMs: Int64 = 10_000

    /// Bot mode tries to join again this often while it has no seat (a raid in progress, a full table).
    public static let botRetryMs: Int64 = 6_000
    /// A host that refused this phone with `JOIN_REFUSAL_TOURNAMENT` is left alone this long (fix5 M5, per host since
    /// fix6): its Raid table stays published while it runs a PvP tournament, which lasts for many minutes, so a booth
    /// phone left in bot mode must not open `rr_ctrl`, send Hello and be turned away every 6 s for all of it.
    public static let botTournamentRetryMs: Int64 = 60_000

    /// The hosts bot mode leaves alone now: each refused this phone with `JOIN_REFUSAL_TOURNAMENT` (`refusedAtMs`, per
    /// host peer key) less than `botTournamentRetryMs` ago. "Nearest" skips them (fix6).
    public static func tournamentHeld(_ refusedAtMs: [String: Int64], nowMs: Int64) -> Set<String> {
        Set(refusedAtMs.filter { nowMs - $0.value < botTournamentRetryMs }.keys)
    }

    /// The tables a join-code bot can join, for `botJoinDue`'s `hosts` (fix6b): the code's documents whose host is in
    /// presence (`reachable`), plus the host that just refused it. A stale document of a host that has gone (documents
    /// stay `open`) is left out, so it can't keep the phone trying every 6 s.
    public static func codeBotHosts(_ candidates: [Candidate], reachable: Set<String>, refusedBy: String?) -> Set<String> {
        Set(candidates.map(\.host).filter { !$0.isEmpty && reachable.contains($0) }).union(refusedBy.map { [$0] } ?? [])
    }

    /// Whether bot mode tries to join now: every `botRetryMs` from `lastTryMs` (0 = no try yet), except while every host
    /// it could join is held (`tournamentHeld`). `hosts`: the hosts of the open tables it saw last ("nearest": every
    /// listed table; a join code: that code's tables); empty = none seen yet, so it tries.
    public static func botJoinDue(nowMs: Int64, lastTryMs: Int64, hosts: Set<String>,
                                  tournamentRefusedAtMs: [String: Int64]) -> Bool {
        if !hosts.isEmpty, hosts.isSubset(of: tournamentHeld(tournamentRefusedAtMs, nowMs: nowMs)) { return false }
        return nowMs - lastTryMs >= botRetryMs
    }

    /// The host to connect to, or nil when no document names one. `reachable`: peer keys in presence.
    /// `ctrlOpen`: this phone has an open `rr_ctrl` to `current` now. `ctrlClosedAtMs`: when its `rr_ctrl` to
    /// `current` last closed (nil: it never had one, i.e. still joining).
    public static func pick(_ candidates: [Candidate], reachable: Set<String>, current: String?,
                            ctrlOpen: Bool = false, ctrlClosedAtMs: Int64? = nil, nowMs: Int64 = 0) -> String? {
        let hosts = candidates.filter { !$0.host.isEmpty }
        let newest = { (list: [Candidate]) in list.max { $0.updatedAt < $1.updatedAt }?.host }
        if let current {
            if ctrlOpen { return current }
            if let ctrlClosedAtMs {
                if nowMs - ctrlClosedAtMs <= holdMs { return current }
                // Presence alone doesn't keep a host whose connects keep failing: another host in presence wins.
                return newest(hosts.filter { reachable.contains($0.host) && $0.host != current }) ?? current
            }
            if reachable.contains(current) { return current }
        }
        if let best = newest(hosts.filter { reachable.contains($0.host) }) { return best }
        if let current, hosts.contains(where: { $0.host == current }) { return current }
        return newest(hosts)
    }
}
