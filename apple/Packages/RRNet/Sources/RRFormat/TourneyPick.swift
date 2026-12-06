import Foundation

// The phone lobby's choices that are not registration rules (those are the shared Kotlin `Registration`): which
// tournament is selected, which one `RR_TOURNEY=register` enters, and whether an entry already carries a hero. Used by
// RRNet `TournamentClient`; android/net's `TournamentClient` (Task 8) makes the same choices.

extension Tourney {
    public enum Pick {
        /// The tournament the lobby shows. `listed`: the lobby's ids, newest first; `mine`: those this phone has a live
        /// entry in. The player's pick while it is listed, or while it is a closed tournament `kept` holds (`closed`: its
        /// closed line, "This tournament was cancelled.", shows in place of a card); else the newest one this phone is
        /// in (a tournament opening later on the mesh doesn't take a registered phone away from its own), else the
        /// newest; with nothing listed the last pick stays. `done`: finished tournaments, which never take the "mine"
        /// preference (a phone that played the last final moves on to a newer registration; a running tournament it is
        /// in still keeps it).
        /// `running`: the listed RUNNING tournaments (phase 4): one this phone is in wins over any other of its own (a newer
        /// registration), so after the D1 M2 release a called match is on screen.
        public static func selected(picked: String?, listed: [String], mine: Set<String> = [], done: Set<String>,
                                    closed: Set<String> = [], running: Set<String> = []) -> String? {
            if let picked, listed.contains(picked) || closed.contains(picked) { return picked }
            return listed.first(where: { mine.contains($0) && running.contains($0) })
                ?? listed.first(where: { mine.contains($0) && !done.contains($0) }) ?? listed.first ?? picked
        }

        /// The lobby's RUNNING tournaments this phone is an entrant of (`kept`'s `mineRunning`, the match client's
        /// tournament); a done, cancelled or registration one never counts. Twin of android/core `TourneyPick.mineRunning`.
        public static func mineRunning(_ items: [(id: String, mine: Bool, stage: Tourney.Status)]) -> Set<String> {
            Set(items.filter { $0.mine && $0.stage == .running }.map(\.id))
        }

        /// The player's pick after a look. `left`: the selected tournament that left the lobby in this look (`left`);
        /// `closed`: those of `left` and `picked` that now read closed (cancelled, started, over: the shared
        /// `Registration.status`); `before`: the lobby's ids before this look. A selected tournament that leaves closed
        /// stays picked so its line shows, whatever else is listed (D1: a cancelled running 2v2 no longer jumps to the
        /// same host's finished 1v1), until a tournament the lobby didn't list before appears (a new registration; never
        /// a done one holding the phone) or the player taps a card. One that left without a closed line (its host gone)
        /// is let go while anything is listed. `mineRunning`: the listed RUNNING tournaments this phone is an entrant of
        /// (D1 M2, phase 4): while there is one, a kept closed pick that is not one of them is let go, so `selected`
        /// returns the phone's own running tournament (a called match must be on screen); a listed pick (a tap on another
        /// card) is never let go. Twin of android/core `TourneyPick.kept`.
        public static func kept(picked: String?, left: String?, closed: Set<String>, before: [String], listed: [String],
                                mineRunning: Set<String>) -> String? {
            let fresh = listed.contains { !before.contains($0) }
            let release = { (id: String) in fresh || (!mineRunning.isEmpty && !mineRunning.contains(id)) }
            if let left, closed.contains(left) { return release(left) ? nil : left }
            guard let picked, !listed.contains(picked) else { return picked }
            if closed.contains(picked) { return release(picked) ? nil : picked }
            return listed.isEmpty ? picked : nil
        }

        /// The selected tournament left the lobby in this look (cancelled, started, over, or its host gone): its id, so
        /// the phone can say why once. `before`: the lobby's ids before this look. A pick that was not in the lobby
        /// before (a closed one carried under an empty lobby) is never announced again.
        public static func left(previous: String?, before: [String], listed: [String]) -> String? {
            guard let previous, before.contains(previous), !listed.contains(previous) else { return nil }
            return previous
        }

        /// `RR_TOURNEY=register`: the newest joinable tournament (`items` newest first), or nil while there is none.
        /// The lobby's notice ("That team is already full. You're registered solo.", a failed write, a closed
        /// tournament's line) is about the tournament that was selected when it was said (`shownFor`): it shows only
        /// while that one is still selected and listed. A new tournament, or the selected one closing, drops it (fix4: a
        /// demoted phone kept the full-team line in the next tournament, where it wasn't registered).
        public static func notice(_ line: String?, shownFor: String?, selected: String?, listed: [String]) -> String? {
            guard let line, let selected, shownFor == selected, listed.contains(selected) else { return nil }
            return line
        }

        /// The tournaments this phone may write its entry in: only those still in registration. A started (running,
        /// done, cancelled) or unknown one is left alone, so no phone writes after it sees the bracket (every automatic
        /// write goes through this). `stage` reads the document's status; nil = not seen. In `ids`' order.
        public static func writable(_ ids: [String], stage: (String) -> Tourney.Status?) -> [String] {
            ids.filter { stage($0) == .registration }
        }

        public static func launchTarget(_ items: [(id: String, joinable: Bool)]) -> String? {
            items.first(where: \.joinable)?.id
        }

        /// The tournaments whose entry this phone rewrites with no team code now: its live entries the shared rule reads
        /// as DEMOTED (`demoted`), skipping one with a write in flight (`inFlight`; it is looked at again once that write is
        /// back). In `live`'s order.
        public static func codesToClear(live: [String], inFlight: (String) -> Bool, demoted: (String) -> Bool) -> [String] {
            live.filter { !inFlight($0) && demoted($0) }
        }
    }
}

extension Tourney {
    /// This phone's entry writes that have not come back through its observer yet, one per tournament (the newest).
    /// Until one does, it is the base for the next write (a hero change straight after REGISTER keeps the place in
    /// line), it decides whether the entry is live (a REGISTER or WITHDRAW in flight), and REGISTER / WITHDRAW taps
    /// for that tournament are ignored. A failed or timed-out write is dropped.
    public struct PendingEntries: Equatable, Sendable {
        private var docs: [String: EntryDoc] = [:]

        public init() {}

        public mutating func wrote(_ e: EntryDoc) { docs[e.tournamentId] = e }

        /// The observer's copy of this phone's entry in `tournamentID`: the write is settled when it is the same.
        public mutating func readBack(_ tournamentID: String, _ doc: EntryDoc?) {
            if let doc, docs[tournamentID] == doc { docs[tournamentID] = nil }
        }

        /// A write that failed or never came back: cleared, unless a newer write has replaced it.
        public mutating func dropped(_ e: EntryDoc) {
            if docs[e.tournamentId] == e { docs[e.tournamentId] = nil }
        }

        public func inFlight(_ tournamentID: String) -> Bool { docs[tournamentID] != nil }

        /// The base for the next write: the pending entry, else the one read back.
        public func previous(_ tournamentID: String, readBack: EntryDoc?) -> EntryDoc? { docs[tournamentID] ?? readBack }

        /// Live: a pending entry that isn't withdrawn; with none pending, what the shared rule says of the read-back one.
        public func isLive(_ tournamentID: String, readBackLive: Bool) -> Bool {
            docs[tournamentID].map { !$0.withdrawn } ?? readBackLive
        }

        /// Tournaments with a write in flight, sorted.
        public var ids: [String] { docs.keys.sorted() }
    }
}

extension Tourney.EntryDoc {
    /// The entry already names this hero (id, name, class and portrait): a hero change that doesn't differ needs no
    /// rewrite (the app announces the selected hero at every launch).
    public func carries(heroID: String, name: String, heroClass: String, portraitID: Int) -> Bool {
        heroId == heroID && self.name == name && self.heroClass == heroClass && portraitId == portraitID
    }
}

extension Tourney {
    /// This phone's entry writes for one tournament run one after another, in the order they were asked for (fix5 N3).
    /// Every write is a full `INSERT … ON ID CONFLICT DO UPDATE` of the same document and is retried after 1 s and 2 s,
    /// so without the chain a REGISTER whose first try failed could land after the WITHDRAW of CLEAR PLAYERS that
    /// followed it, and bring the entry back to life with nobody to withdraw it. Twin: android/core `WriteChain`.
    @MainActor
    public final class WriteChain {
        private var last: [String: Task<Void, Never>] = [:]

        public init() {}

        /// Runs `work` once every earlier one for `key` (a tournament id) has finished. Never blocks the caller.
        public func run(_ key: String, _ work: @escaping @MainActor () async -> Void) {
            let previous = last[key]
            last[key] = Task { @MainActor in
                await previous?.value
                await work()
            }
        }
    }
}

