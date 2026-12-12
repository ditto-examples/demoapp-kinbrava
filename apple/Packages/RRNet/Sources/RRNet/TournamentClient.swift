@_spi(PreviewDataStreams) import DittoSwift
import AudioToolbox
import Foundation
import Observation
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif

/// The phone's side of the PvP Tournament registration (phase 2): the lobby of open tournaments, the selected one's
/// status, and this phone's one entry per tournament (1v1 REGISTER; 2v2 CREATE A TEAM, JOIN A TEAM, PLAY SOLO, LEAVE
/// TEAM; a hero change, WITHDRAW, CLEAR PLAYERS FROM DEVICE).
/// Every rule and line of text comes from the shared `Registration` through `TourneyPhoneRules`; the entry is RRFormat's
/// `Tourney.EntryDoc`, written with `TournamentSync.write` (phase 3 and 4 add the ladder and the match streams here).
/// Android twin: android/net `TournamentClient` (Task 8).
///
/// - `lobby` and `status` are recomputed on every `DittoStatus.tourneyData` change and every presence change (the
///   host must be in presence for a tournament to be listed, unless this phone is in it).
/// - One entry per device and tournament, `_id {tournamentId, playerId}`: REGISTER, a hero change and WITHDRAW all
///   rewrite the same document (`Registration.nextEntry` keeps the place in line on a hero change). A withdrawal is
///   `withdrawn: true`, never a DELETE.
/// - A hero change rewrites every live entry of this phone at once (one hero per device); the shelf is on the lobby,
///   so the selected hero is the entered hero. It keeps the entry's team code.
/// - 2v2: the team code is the entry's `teamCode`. CREATE writes a fresh code (`newTeamCode`), JOIN the typed one once
///   `joinCheck` allows it (nothing is written otherwise; the notice says why), PLAY SOLO and LEAVE TEAM write "". Every
///   one of them registers too, or rewrites the entry in place (the place in line is kept). CREATE marks the entry as
///   the code's `teamCreator`, so it always keeps that team.
/// - A DEMOTED entry (its code was taken by two others first) clears its own code at once (`leaveFullTeams`): it is the
///   entry's only writer, so it never silently becomes someone's partner later; the demoted line stays as the notice.
/// - Every entry's times are clamped by the shared rule against the documents this phone sees (`nextEntry`'s `data`).
@MainActor
@Observable
public final class TournamentClient {
    @ObservationIgnored private var bootstrap: DittoBootstrap?
    @ObservationIgnored private var rules: TourneyPhoneRules?
    @ObservationIgnored private var presenceObserver: DittoObserver?
    @ObservationIgnored private var launchTask: Task<Void, Never>?
    @ObservationIgnored private var attached = false
    /// This install's player id as hex (`Hello.player_id`, `TableClient.playerIDData`).
    @ObservationIgnored private var playerID = ""
    /// The same id as bytes (`TourneyHello.player_id`).
    @ObservationIgnored private var playerIDData = Data()
    /// Peer keys in Ditto's presence graph.
    @ObservationIgnored private var inPresence: Set<String> = []
    /// The selected hero (the app passes every selection), written into every entry.
    @ObservationIgnored private var hero: HeroCharacter?

    public init() {}

    /// The open tournaments this phone may see, newest first.
    public private(set) var lobby: [TourneyLobbyItem] = []
    /// The player's pick (tap on a card), or a selected tournament that left the lobby closed (`Tourney.Pick.kept`).
    private var picked: String?
    /// `picked` when it is a closed tournament no longer listed, kept so its line shows (`Tourney.Pick.kept`, D1).
    private var keptClosed: Set<String> = []
    /// This phone's entry writes not read back yet.
    private var pending = Tourney.PendingEntries()
    /// Entry writes per tournament, one after another (fix5 N3: a retried write never lands over a later one).
    @ObservationIgnored private let writes = Tourney.WriteChain()
    /// The tournament the lobby shows: the player's pick while it is listed, else the newest one this phone is in, else
    /// the newest (`Tourney.Pick.selected`).
    public var selectedID: String? {
        get { Tourney.Pick.selected(picked: picked, listed: lobby.map(\.id), mine: Set(lobby.filter(\.mine).map(\.id)),
                                         done: Set(lobby.filter { $0.stage == .done }.map(\.id)), closed: keptClosed,
                                         running: Tourney.Pick.mineRunning(lobby.map { ($0.id, $0.mine, $0.stage) })) }
        set {
            guard newValue != picked else { return }
            picked = newValue
            keptClosed = []
            notice = nil
            recompute()
        }
    }
    /// This phone's entry in `selectedID` (nil when nothing is selected or its document is gone).
    public private(set) var status: TourneyPhoneStatus?
    /// A line for the last action (a failed write, a tournament that left the lobby), cleared by the next action, and
    /// shown only while the tournament it was said under is selected and listed (`noticeFor`, `Tourney.Pick.notice`).
    public private(set) var notice: String?
    /// The tournament selected when `notice` was said (`say`).
    @ObservationIgnored private var noticeFor: String?

    /// Sets the notice for the tournament selected now.
    private func say(_ line: String?) {
        notice = line
        noticeFor = selectedID
    }
    /// The lobby's fixed words; nil until attached (observed, so the lobby draws them once they are set).
    public private(set) var text: TourneyPhoneText?
    /// The selected tournament's ladder once it has started (`Ladder.phone`); nil while it is a registration, or when
    /// the bracket can't be read whole. While it is set the lobby shows the ladder and no registration button.
    public private(set) var ladder: TourneyPhoneLadder?
    /// The selected tournament has started or is over (its card says so), whether or not its bracket could be read.
    public var started: Bool { selected.map { $0.stage != .registration } ?? false }
    /// The selected tournament's card.
    public var selected: TourneyLobbyItem? { lobby.first { $0.id == selectedID } }
    /// Phase 4: this phone's match in the selected tournament is called or live (`ladder.up`); nil otherwise.
    public var up: TourneyPhoneUp? { ladder?.up }
    /// Phase 4: another match of the selected tournament is live (`ladder.nowLine`, "Now playing: …"); nil otherwise.
    public var nowLine: String? { ladder?.nowLine }
    /// Phase 6 (Decision 7): the booth changed my last match in the selected tournament ("The booth changed your last
    /// result: {a} beat {b}." / "The booth will replay your last match.", `TourneyPhoneRules.correctionLine`), said once
    /// and kept until my next match is up or another tournament shows (`TourneyCorrectionNotice`).
    public var correction: String? { correctionNotice?.line }
    private var correctionNotice: TourneyCorrectionNotice?
    /// Phase 7 Task 8 (M8): announce each correction once, not on every appearance of the ladder.
    /// Not observed: `take` changes its `said` side, and observing that would render the ladder once more after each
    /// announcement. Its `seen` side is mirrored in the observed `correctionSerial`.
    @ObservationIgnored private var correctionAnnouncer = TourneyCorrectionAnnouncer()
    /// The corrections seen (`TourneyCorrectionAnnouncer.seen`, observed): the ladder asks `correctionToAnnounce` when it
    /// changes, so a new correction with the same words as the last is said too.
    public private(set) var correctionSerial = 0
    /// The ladder shows the correction line (`correction`): the line VoiceOver should hear now, once per correction; nil
    /// otherwise (`TourneyCorrectionAnnouncer`).
    public func correctionToAnnounce() -> String? { correctionAnnouncer.take(correction) }
    /// The documents of the last look (the correction line compares two looks).
    @ObservationIgnored private var lastData: TourneyData?
    /// Phase 6: the last running match of mine the document named `done` (`TourneyMatchGate.Shown.sawDone`: a match
    /// called again after that is played again).
    @ObservationIgnored private var doneSeen: TourneyMatchGate.Match?

    /// Phase 4: this phone's match (`TourneyMatchClient`). It runs while MY running tournament's `ladder.up` is set and
    /// the tournament screen shows, whichever card is selected (a called match takes the screen), and until its result
    /// has been shown; the screen draws it while `matchClient.running`.
    public let matchClient = TourneyMatchClient()
    /// The tournament screen is showing (PlayerView): the match client connects only then.
    @ObservationIgnored private var screenActive = false

    /// Phase 5: the tournament this phone watches (WATCH), nil when not watching. It keeps watching from match to match
    /// until STOP WATCHING, Back, leaving the screen, its own match being called (after which the ladder shows: one tap
    /// to watch again, Decision 2), or the tournament being over.
    public private(set) var watchingID: String?
    public var watching: Bool { watchingID != nil }
    /// `RR_TOURNEY_WATCH=1` (test runs, this launch): press WATCH whenever it shows (Decision 11).
    @ObservationIgnored private let autoWatch = TourneySwitch.watch(ProcessInfo.processInfo.environment["RR_TOURNEY_WATCH"])
    /// The last match the call alert sounded for ("<tournament> <match>"; Decision 9: never twice for one match).
    @ObservationIgnored private var lastAlerted: String?

    /// PlayerView: the tournament screen came or went. Leaving it stops the match client (its hub closes).
    public func setScreenActive(_ active: Bool) {
        guard active != screenActive else { return }
        screenActive = active
        updateMatch()
    }

    /// Once Ditto has started (or failed to): the rule adapter and this install's player id. Watches the tournament
    /// documents and presence from now on.
    /// Once only, as the Kotlin twin: a second call (a second macOS window runs the player's `.task` again) is ignored,
    /// so one `watchDocuments` chain and one presence observer serve every window.
    public func attach(bootstrap: DittoBootstrap, rules: TourneyPhoneRules, playerID: Data) {
        guard !attached else { return }
        attached = true
        self.bootstrap = bootstrap
        self.rules = rules
        text = rules.phoneText
        self.playerID = Self.hex(playerID)
        self.playerIDData = playerID
        matchClient.attach(bootstrap: bootstrap)
        matchClient.startingIn = rules.phoneText.startingIn
        matchClient.onDone = { [weak self] in self?.updateMatch() }
        matchClient.onWatchChange = { [weak self] in self?.updateMatch() }
        matchClient.text = rules.phoneText
        matchClient.hitLine = { [weak rules] hit, caster, target, card, aimed in
            rules?.watchLine(hit, casterName: caster, targetName: target, cardName: card, aimedName: aimed) ?? ""
        }
        matchClient.teamName = { [weak rules] names in rules?.teamName(names) ?? "" }
        matchClient.seatLookup = { [weak self] tid, mid in
            guard let self, let rules = self.rules, let data = self.bootstrap?.status.tourneyData else { return nil }
            return rules.match(data, tournamentID: tid, matchID: mid)
        }
        presenceObserver?.stop()
        if let ditto = bootstrap.ditto {
            inPresence = Set(ditto.presence.graph.remotePeers.map(\.peerKey))
            presenceObserver = ditto.presence.observe { @Sendable [weak self] graph in
                let keys = Set(graph.remotePeers.map(\.peerKey))
                Task { @MainActor in self?.presenceChanged(keys) }
            }
        }
        watchDocuments()
        recompute()
    }

    // MARK: - Actions

    /// A write for the selected tournament has not come back yet: REGISTER and WITHDRAW wait (taps are ignored).
    public var writing: Bool { selectedID.map(pending.inFlight) ?? false }

    /// WATCH (phase 5): watch the selected tournament's matches, read-only, while the ladder offers it (`canWatch`).
    public func watch() {
        guard let id = selectedID, ladder?.canWatch == true, !matchClient.running else { return }
        AppLog.log("tourney: WATCH \(id)")
        watchingID = id
        updateMatch()
    }

    /// STOP WATCHING or Back (phase 5): the ladder shows again; the hub closes, and the host frees the place once its
    /// peer snapshot no longer lists the stream (within about 300 ms, or up to `snapshotGraceMs` (3 s) after a fresh welcome).
    /// Fix round 1: then the link gate runs again at once (the booth's link comes back without waiting for a document).
    public func stopWatching() {
        guard watchingID != nil else { return }
        stopWatchingNow()
        updateMatch()
    }

    /// STOP WATCHING without the follow-up look (`updateWatch` is already inside one).
    private func stopWatchingNow() {
        guard watchingID != nil else { return }
        AppLog.log("tourney: stopped watching \(watchingID ?? "")")
        watchingID = nil
        if matchClient.watching { matchClient.stop() }
    }

    /// REGISTER the hero into the selected tournament (1v1; 2v2 registers through its team buttons).
    public func register(hero: HeroCharacter) {
        self.hero = hero
        notice = nil
        recompute()
        guard let id = selectedID, !started, !pending.inFlight(id), selected?.format == .oneVOne, status?.canRegister == true else { return }
        write(id, hero: tourneyHero(hero), teamCode: "", withdrawn: false, label: "registered")
    }

    /// The selected 2v2 tournament, when a team button may write into it now: listed, nothing in flight, and the shared
    /// rule allows the choice (`allowed` reads the status).
    private func teamTarget(_ allowed: (TourneyPhoneStatus) -> Bool) -> String? {
        guard let id = selectedID, !started, !pending.inFlight(id), selected?.format == .twoVTwo, let status, allowed(status) else { return nil }
        return id
    }

    /// CREATE A TEAM (2v2): registers the hero (or rewrites the entry) with a code no entry of the tournament carries now;
    /// the lobby then shows it with `Registration.GIVE_CODE`. True when the entry was written (the lobby clears its
    /// TEAM CODE field).
    @discardableResult
    public func createTeam(hero: HeroCharacter) -> Bool {
        self.hero = hero
        notice = nil
        recompute()
        guard let id = teamTarget(\.canCreateTeam), let rules, let data = bootstrap?.status.tourneyData else { return false }
        let code = rules.newTeamCode(data, tournamentID: id, seed: Int64.random(in: .min ... .max))
        guard !code.isEmpty else { return false }
        return write(id, hero: tourneyHero(hero), teamCode: code, withdrawn: false, label: "team \(code) created", createsTeam: true)
    }

    /// JOIN A TEAM (2v2) with a typed code: checked against the entries this phone can see (`Registration.joinCheck`).
    /// OK registers with the code; this phone's own code does nothing; anything else writes nothing and the notice says
    /// why ("No team with that code.", "That team is already full.", "A team code is 4 letters."). nil when no check ran
    /// or the write could not be made.
    @discardableResult
    public func joinTeam(code typed: String, hero: HeroCharacter) -> TourneyJoinCheck? {
        self.hero = hero
        notice = nil
        recompute()
        guard let id = teamTarget(\.canPickTeam), let rules, let data = bootstrap?.status.tourneyData else { return nil }
        let code = rules.typedCode(typed)
        let (check, line) = rules.joinCheck(data, tournamentID: id, typed: code, myPlayerID: playerID)
        switch check {
        case .ok:
            // `.ok` only when the entry was written (Kotlin's `joinNow` returns null otherwise): the field clears on it.
            guard write(id, hero: tourneyHero(hero), teamCode: code, withdrawn: false, label: "joined team \(code)") else { return nil }
        case .ownTeam: break
        case .badCode, .noSuchTeam, .teamFull: say(line)
        }
        return check
    }

    /// PLAY SOLO (2v2): registers the hero (or rewrites the entry) with no team code; the host pairs solos at the start.
    /// True when the entry was written.
    @discardableResult
    public func playSolo(hero: HeroCharacter) -> Bool {
        self.hero = hero
        notice = nil
        recompute()
        guard let id = teamTarget(\.canPlaySolo) else { return false }
        return write(id, hero: tourneyHero(hero), teamCode: "", withdrawn: false, label: "solo")
    }

    /// LEAVE TEAM (2v2): back to solo, still registered with the same place in line (spec "Leaving"); the partner, if
    /// any, waits for a partner again. True when the entry was written.
    @discardableResult
    public func leaveTeam() -> Bool {
        notice = nil
        guard let id = teamTarget(\.canLeaveTeam), let who = hero.map(tourneyHero) ?? carriedHero(id) else { return false }
        return write(id, hero: who, teamCode: "", withdrawn: false, label: "left the team")
    }

    /// The code field as typed (`Registration.typedCode`): upper-cased, letters only, at most 4.
    public func typedCode(_ raw: String) -> String { rules?.typedCode(raw) ?? raw }

    /// WITHDRAW from the selected tournament: one tap, no question (REGISTER undoes it, with a new place in line).
    public func withdraw() {
        notice = nil
        guard let id = selectedID, !started, !pending.inFlight(id), status?.canWithdraw == true else { return }
        withdrawEntry(id, label: "withdrawn")
    }

    /// The selected hero changed (picked, edited or deleted on the shelf, or set at launch; nil when the last hero was
    /// deleted). The lobby's next look rewrites every live entry with it (`followHero`).
    public func heroChanged(_ hero: HeroCharacter?) {
        guard hero != self.hero else { return }
        self.hero = hero
        recompute() // "Pick or make a hero first." comes or goes; live entries follow the hero
    }

    /// CLEAR PLAYERS FROM DEVICE, called before the new player id is used anywhere: every live entry of the old id is
    /// withdrawn (not orphaned), then the phone uses `newPlayerID`. A withdrawal that fails is logged as an orphaned
    /// live entry (tournament and old player id).
    public func clearPlayer(newPlayerID: Data) {
        let old = playerID
        for id in liveEntryIDs() { withdrawEntry(id, label: "withdrawn (players cleared)", clearing: old) }
        hero = nil
        picked = nil
        keptClosed = []
        notice = nil
        launchTask?.cancel()
        launchTask = nil
        playerID = Self.hex(newPlayerID)
        playerIDData = newPlayerID
        watchingID = nil
        matchClient.stop() // the old id's match is not this player's
        matchClient.shown = nil
        doneSeen = nil
        correctionNotice = nil
        pending = Tourney.PendingEntries() // the old id's writes are no base for the new id's
        recompute()
    }

    /// `RR_TOURNEY=register|create|solo|join:CODE` (test runs, this launch only, never saved; `TourneySwitch.phone`).
    /// `register`: as soon as a joinable 1v1 tournament appears, select the newest and register the selected hero into it
    /// (polls every 0.5 s, as `RR_ARENA=join`). `create`, `solo`, `join:CODE`: the same with a joinable 2v2 tournament and
    /// that button. `join:CODE` waits up to 10 s for the team to appear ("No team with that code." until then), so a
    /// partner launched with its creator finds the code; any other refusal shows its line and stops.
    public func applyLaunchSwitch(hero: HeroCharacter?) {
        guard launchTask == nil, let value = ProcessInfo.processInfo.environment["RR_TOURNEY"] else { return }
        if let hero { self.hero = hero }
        switch TourneySwitch.phone(value) {
        case .register:
            AppLog.log("tourney: RR_TOURNEY=register: registering into the newest joinable tournament once one appears")
            launchTask = Task { [weak self] in
                while let self, !Task.isCancelled {
                    if self.tryLaunchRegister() { self.launchTask = nil; return }
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        case .create, .solo, .join:
            guard let action = TourneySwitch.phone(value) else { return }
            AppLog.log("tourney: RR_TOURNEY=\(value): acting in the newest joinable 2v2 tournament once one appears")
            launchTask = Task { [weak self] in
                var noTeamYet = 0
                while let self, !Task.isCancelled {
                    switch self.tryLaunchTeam(action) {
                    case .done: self.launchTask = nil; return
                    case .noTeamYet:
                        noTeamYet += 1
                        if noTeamYet >= Self.joinTries {
                            AppLog.log("tourney: RR_TOURNEY=\(value): no team with that code after 10 s; stopped", level: .error)
                            self.launchTask = nil
                            return
                        }
                    case .notYet: break
                    }
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        case nil:
            AppLog.log("tourney: RR_TOURNEY=\(value) is not register, create, solo or join:CODE on a phone; ignored", level: .error)
        }
    }

    /// One look for `RR_TOURNEY=register`: true when done (registered, or already in).
    private func tryLaunchRegister() -> Bool {
        // 1v1 only: a 2v2 tournament is entered through its team buttons (create, solo, join:CODE).
        guard let target = Tourney.Pick.launchTarget(lobby.map { ($0.id, $0.joinable && $0.stage == .registration && $0.format == .oneVOne) }) else { return false }
        if selectedID != target { selectedID = target }
        if status?.canWithdraw == true { return true }
        guard let hero, status?.canRegister == true else { return false }
        AppLog.log("tourney: RR_TOURNEY=register: registering \(hero.name) into \(target)")
        register(hero: hero)
        return true
    }

    /// `join:CODE` looks this many times (every 0.5 s) for the team before giving up.
    private static let joinTries = 20

    private enum LaunchStep { case done, notYet, noTeamYet }

    /// One look for `RR_TOURNEY=create|solo|join:CODE`.
    private func tryLaunchTeam(_ action: TourneySwitch.Phone) -> LaunchStep {
        guard let target = Tourney.Pick.launchTarget(lobby.map { ($0.id, $0.joinable && $0.stage == .registration && $0.format == .twoVTwo) }) else { return .notYet }
        if selectedID != target { selectedID = target }
        guard let hero, let status, !writing else { return .notYet }
        switch action {
        case .create:
            if [.waitingForPartner, .partnerOnWaitingList, .team].contains(status.teamState) { return .done }
            guard status.canCreateTeam else { return status.canWithdraw ? .done : .notYet }
            AppLog.log("tourney: RR_TOURNEY=create: creating a team with \(hero.name) in \(target)")
            createTeam(hero: hero)
        case .solo:
            if status.teamState == .solo { return .done }
            guard status.canPlaySolo else { return status.canWithdraw ? .done : .notYet }
            AppLog.log("tourney: RR_TOURNEY=solo: \(hero.name) plays solo in \(target)")
            playSolo(hero: hero)
        case .join(let code):
            if status.teamState == .team { return .done }
            guard status.canPickTeam else { return status.canWithdraw ? .done : .notYet }
            AppLog.log("tourney: RR_TOURNEY=join:\(code): \(hero.name) joins in \(target)")
            if joinTeam(code: code, hero: hero) == .noSuchTeam { return .noTeamYet }
        case .register:
            return .done
        }
        return .done
    }

    // MARK: - Writes

    /// This phone's entry in `id` as the next write should build on it: a write not read back yet, else the observer's.
    private func base(_ id: String) -> Tourney.EntryDoc? {
        guard let rules, let data = bootstrap?.status.tourneyData else { return nil }
        return pending.previous(id, readBack: rules.myEntry(data, tournamentID: id, myPlayerID: playerID))
    }

    /// The hero this phone's entry in `id` carries (the shelf may be empty after CLEAR PLAYERS or a delete).
    private func carriedHero(_ id: String) -> TourneyHero? {
        base(id).map {
            TourneyHero(heroID: $0.heroId, name: $0.name, classID: $0.heroClass, portraitID: $0.portraitId,
                        peerKey: $0.peerKey, deviceCode: $0.deviceCode)
        }
    }

    private func withdrawEntry(_ id: String, label: String, clearing oldPlayerID: String? = nil) {
        // The withdrawal keeps the hero it carried.
        guard let who = carriedHero(id) ?? hero.map(tourneyHero) else { return }
        write(id, hero: who, teamCode: "", withdrawn: true, label: label, clearing: oldPlayerID)
    }

    /// How long a successful write may take to come back through the observer before it stops blocking the buttons.
    private static let settleNs: UInt64 = 5_000_000_000

    /// `teamCode` nil keeps the entry's code (a hero change); a withdrawal always clears it (both `Registration.nextEntry`).
    /// True when the write was handed to Ditto (its result comes later: a failure sets the notice).
    @discardableResult
    private func write(_ tournamentID: String, hero: TourneyHero, teamCode: String?, withdrawn: Bool, label: String,
                       clearing oldPlayerID: String? = nil, createsTeam: Bool = false) -> Bool {
        guard let rules, let ditto = bootstrap?.ditto, let data = bootstrap?.status.tourneyData else {
            say(rules?.phoneText.writeFailed)
            AppLog.log("tourney: can't write the entry for \(tournamentID): Ditto isn't running", level: .error)
            if let oldPlayerID { Self.logOrphan(tournamentID, oldPlayerID) }
            return false
        }
        let entry = rules.nextEntry(data, previous: base(tournamentID), tournamentID: tournamentID, myPlayerID: playerID, hero: hero,
                                    teamCode: teamCode, withdrawn: withdrawn, createsTeam: createsTeam, nowMs: Self.nowMs())
        pending.wrote(entry)
        // After every earlier write for this tournament, so CLEAR PLAYERS' withdrawal can't be overtaken by a retry.
        writes.run(tournamentID) { [weak self] in
            let ok = await TournamentSync.writeAndWait(entry.writeDocument, into: Tourney.Collections.entries, ditto: ditto,
                                                label: "entry \(tournamentID) \(label)")
            self?.written(entry, ok: ok, clearing: oldPlayerID)
        }
        return true
    }

    private func written(_ entry: Tourney.EntryDoc, ok: Bool, clearing oldPlayerID: String?) {
        guard ok else {
            if oldPlayerID == nil { pending.dropped(entry) } // after CLEAR PLAYERS the pending set is the new id's
            say(rules?.phoneText.writeFailed)
            if let oldPlayerID { Self.logOrphan(entry.tournamentId, oldPlayerID) }
            return
        }
        guard oldPlayerID == nil else { return }
        // Written; it normally comes back at once. If it doesn't, stop blocking the buttons after a while.
        Task { [weak self] in
            try? await Task.sleep(nanoseconds: Self.settleNs)
            guard let self, self.pending.previous(entry.tournamentId, readBack: nil) == entry else { return }
            AppLog.log("tourney: entry \(entry.tournamentId) not read back after 5 s; buttons free again", level: .warning)
            self.pending.dropped(entry)
            self.recompute()
        }
    }

    private static func logOrphan(_ tournamentID: String, _ oldPlayerID: String) {
        AppLog.log("tourney: CLEAR PLAYERS could not withdraw player \(oldPlayerID) from \(tournamentID): its entry stays live "
            + "(orphaned); REMOVE it on the host", level: .error)
    }

    private func tourneyHero(_ hero: HeroCharacter) -> TourneyHero {
        TourneyHero(heroID: hero.id, name: hero.name, classID: hero.classID, portraitID: hero.portraitID,
                    peerKey: bootstrap?.ditto?.presence.graph.localPeer.peerKey ?? "", deviceCode: DeviceCode.current)
    }

    /// The tournaments where this phone has a live entry it may still change (registered or on the waiting list),
    /// counting a write not read back yet (`Tourney.PendingEntries.isLive`).
    /// Every automatic write goes through `Tourney.Pick.writable`: a started tournament's entry is never written again
    /// (the host froze the bracket; the frozen entrants are the truth).
    private func liveEntryIDs() -> [String] {
        guard let rules, let data = bootstrap?.status.tourneyData else { return [] }
        let ids = Set(lobby.filter(\.mine).map(\.id)).union(pending.ids)
        let writable = Tourney.Pick.writable(ids.sorted()) { rules.stage(data, tournamentID: $0) }
        return writable.filter { id in
            guard lobby.contains(where: { $0.id == id }) else { return false } // only a listed (open) tournament
            let readBackLive = rules.status(data, tournamentID: id, myPlayerID: playerID, hasHero: true)?.canWithdraw == true
            return pending.isLive(id, readBackLive: readBackLive)
        }
    }

    // MARK: - Recompute

    private func presenceChanged(_ keys: Set<String>) {
        guard keys != inPresence else { return }
        inPresence = keys
        AppLog.log("tourney: \(keys.count) peer(s) in presence: \(keys.sorted().map { String($0.prefix(14)) }.joined(separator: ", "))")
        recompute()
    }

    /// Re-arms on every change of the tournament documents (`withObservationTracking` fires once per registration).
    private func watchDocuments() {
        guard let status = bootstrap?.status else { return }
        withObservationTracking { _ = status.tourneyData } onChange: { [weak self] in
            Task { @MainActor in
                self?.recompute()
                self?.watchDocuments()
            }
        }
    }

    private func recompute() {
        guard let rules, let data = bootstrap?.status.tourneyData else { return }
        for id in pending.ids { pending.readBack(id, rules.myEntry(data, tournamentID: id, myPlayerID: playerID)) }
        let before = selectedID
        let wasListed = lobby.map(\.id)
        let items = rules.lobby(data, myPlayerID: playerID, inPresence: inPresence, nowMs: Self.nowMs())
        if items != lobby { lobby = items }
        let listed = items.map(\.id)
        // The selected tournament closed in this look (cancelled, started, over): it stays selected, whatever else is
        // listed, so its line ("This tournament was cancelled.") shows in place of a card, until a tournament the lobby
        // didn't list before appears or the player taps a card (`Tourney.Pick.kept`, D1). One whose host has gone just
        // leaves.
        let gone = Tourney.Pick.left(previous: before, before: wasListed, listed: listed)
        let closedLine = { (id: String) -> String? in
            rules.status(data, tournamentID: id, myPlayerID: self.playerID, hasHero: true).flatMap { $0.state == .closed ? $0.line : nil }
        }
        let closed = Set([gone, picked].compactMap { $0 }.filter { !listed.contains($0) && closedLine($0) != nil })
        // D1 M2: an entrant of a running tournament goes back to it from another host's closed registration.
        let mineRunning = Tourney.Pick.mineRunning(items.map { ($0.id, $0.mine, $0.stage) })
        let next = Tourney.Pick.kept(picked: picked, left: gone, closed: closed, before: wasListed, listed: listed,
                                     mineRunning: mineRunning)
        if next != picked { picked = next }
        let nextKept: Set<String> = next.map { closed.contains($0) ? [$0] : [] } ?? []
        if nextKept != keptClosed { keptClosed = nextKept }
        // Closed in the same look as a new tournament appeared: said once under the newest, now selected (as phase 2).
        if let gone, closed.contains(gone), next != gone { say(closedLine(gone)) }
        // A notice said under another tournament, or under one that has closed, goes (a demoted phone's full-team line
        // must not follow it into the next tournament).
        let kept = Tourney.Pick.notice(notice, shownFor: noticeFor, selected: selectedID, listed: listed)
        if kept != notice { notice = kept }
        var now = selectedID.flatMap { rules.status(data, tournamentID: $0, myPlayerID: playerID, hasHero: hero != nil) }
        // Only a listed tournament can be entered; one that isn't keeps nothing but its closed line.
        if let id = selectedID, !listed.contains(id), now?.state != .closed { now = nil }
        if now != status { status = now }
        let nextLadder = selectedID.flatMap { id in
            lobby.contains { $0.id == id && $0.stage != .registration } ? rules.ladder(data, tournamentID: id, myPlayerID: playerID) : nil
        }
        if nextLadder != ladder { ladder = nextLadder }
        updateCorrection(data)
        leaveFullTeams()
        followHero()
        updateMatch()
    }

    /// Phase 6: the booth's change to my last match in the selected tournament, between the last look and this one; the
    /// line is said once (logged) and kept through later looks (`TourneyCorrectionNotice.next`).
    private func updateCorrection(_ data: TourneyData) {
        guard let rules else { return }
        let before = lastData
        lastData = data
        let id = ladder == nil ? nil : selectedID
        let line = id.flatMap { rules.correctionLine(before: before, now: data, tournamentID: $0, myPlayerID: playerID) }
        if let line, let id {
            AppLog.log("tourney: \(id): \(line)")
            correctionAnnouncer.changed()
            correctionSerial = correctionAnnouncer.seen
        }
        let next = TourneyCorrectionNotice.next(correctionNotice, line: line, tournamentID: id, up: ladder?.up != nil)
        if next != correctionNotice { correctionNotice = next }
    }

    /// The match, the watch and the booth-ping link, on every look, screen change and match-client callback.
    private func updateMatch() {
        updateMatchAndWatch()
        updateLink()
    }

    /// Booth ping (plan 2026-12-04 Task 4): the quiet link to the host of my open or running tournament
    /// (`TourneyLinkGate.target`) while the Tournament screen shows and no match or watch runs (`TourneyLinkGate.decide`;
    /// `linked` is link mode, refused or not). A link to another tournament or host starts again. The retry after a
    /// refusal is the match client's own (`linkDue`, its 100 ms ticker).
    private func updateLink() {
        guard let rules, let data = bootstrap?.status.tourneyData else { return }
        let target = TourneyLinkGate.target(lobby.map { ($0.id, $0.mine, $0.stage) }, selected: selectedID)
        let host = target.flatMap { rules.hostPeerKey(data, tournamentID: $0) }.flatMap { $0.isEmpty ? nil : $0 }
        let tid = host == nil ? nil : target
        let m = matchClient
        let action = TourneyLinkGate.decide(screenActive: screenActive, entrant: tid != nil, tournamentID: tid,
                                            matchOrWatchRunning: m.running || m.watching, linked: m.linking)
        switch action {
        case .stop: m.stopLink()
        case .start:
            m.link(tournamentID: tid!, hostPeerKey: host!, playerID: playerIDData, heroID: hero?.id ?? "")
        case .none:
            // Still wanted, but for another tournament or a relaunched host: link again.
            if m.linking, let tid, let host, tid != m.tournamentID || host != m.hostPeerKey && m.hostPeerKey != nil {
                m.link(tournamentID: tid, hostPeerKey: host, playerID: playerIDData, heroID: hero?.id ?? "")
            }
        }
    }

    /// Starts, moves or stops the match client from MY running tournament's `ladder.up` (not the selected card's).
    /// FINISHED / REPLAY stays on screen for its 4 s after the document has moved on (`showingResult`); then the
    /// client stops itself and calls back here.
    private func updateMatchAndWatch() {
        guard let rules, let data = bootstrap?.status.tourneyData else { return }
        let mine = Tourney.Pick.mineRunning(lobby.map { ($0.id, $0.mine, $0.stage) })
        let target: (id: String, up: TourneyPhoneUp, match: TourneyPhoneMatch)? = screenActive
            ? lobby.lazy.filter { mine.contains($0.id) }.compactMap { item -> (String, TourneyPhoneUp, TourneyPhoneMatch)? in
                guard let up = rules.ladder(data, tournamentID: item.id, myPlayerID: self.playerID)?.up,
                      let m = rules.match(data, tournamentID: item.id, matchID: up.matchId) else { return nil }
                return (item.id, up, m)
            }.first
            : nil
        let targetMatch = target.map { TourneyMatchGate.Match(tournamentID: $0.id, matchID: $0.up.matchId) }
        // Phase 5, the call alert: YOU'RE UP for a new match buzzes and sounds once (not again on a REPLAY).
        let upKey = target.map { "\($0.id) \($0.up.matchId)" }
        if Tourney.CallAlert.shouldAlert(lastAlerted: lastAlerted, upMatchID: upKey) {
            lastAlerted = upKey
            AppLog.log("tourney: call alert for \(upKey ?? "")\(matchClient.watching ? " (was watching)" : "")")
            CallAlert.play()
        }
        // Task 8 Bug 3: my running match is played in the document but its FINISHED hasn't come (the document can sync
        // first, or the streams were down): the document's result shows, so the gate keeps it on screen for its 4 s.
        // Phase 6: on every document change, so a changed winner or a forfeit (`how`) shows too (`documentResult`).
        if let running = matchClient.runningMatch,
           let result = rules.match(data, tournamentID: running.tournamentID, matchID: running.matchID)?.result {
            doneSeen = running
            if running != targetMatch {
                matchClient.core.documentResult(matchID: running.matchID, winnerTeam: result.winnerTeam, forfeit: result.forfeit)
            }
        }
        // A shown match called again after it was live (a relaunched host), or after the document said it was done (phase
        // 6: PLAY AGAIN, RESTART after it ended), is forgotten, so it starts again.
        var shown = matchClient.shown
        if var s = shown, s.match == doneSeen, !s.sawDone { s.sawDone = true; shown = s }
        let shownDoc = shown.flatMap { rules.match(data, tournamentID: $0.match.tournamentID, matchID: $0.match.matchID) }
        // Fix round 1: the document agreeing with what was shown clears the stale results (`afterDocument`).
        if var s = shown { s.results = s.results.afterDocument(shownDoc?.result); shown = s }
        shown = TourneyMatchGate.shownAfter(shown, target: targetMatch, targetLive: target?.up.live ?? false,
                                            shownDone: shownDoc?.result != nil)
        // Phase 6 (Task 2 handoff): the document changed the result of my last match after it was shown (a booth
        // correction, a forfeit whose FINISHED came too late): logged, and shown again while nothing else runs.
        if let s = shown, let fix = TourneyMatchGate.correction(s, document: shownDoc?.result) {
            let won = s.team == fix.winnerTeam
            AppLog.log("tourney: the result of \(s.match.matchID) changed in the document: \(won ? "won" : "lost")\(fix.forfeit ? " (forfeit)" : "")")
            var seen = s
            seen.results.shown = fix
            shown = seen
            if screenActive, !matchClient.running, !matchClient.watching {
                matchClient.showCorrected(seen, result: fix, seats: shownDoc)
                shown = nil
            }
        }
        if shown != matchClient.shown { matchClient.shown = shown }
        let action = TourneyMatchGate.decide(
            screenActive: screenActive, target: targetMatch,
            running: matchClient.runningMatch, showingResult: matchClient.showingResult, shown: shown?.match)
        switch action {
        case .keep: return
        case .none: updateWatch(); return
        case .stop: matchClient.stop(); updateWatch(); return
        case .start: break
        }
        guard let target else { return }
        // My match is called while watching: fighter on the same hub; afterwards the ladder (Decision 2).
        if watchingID != nil {
            AppLog.log("tourney: my match \(target.up.matchId) is called: watching ends")
            watchingID = nil
        }
        // A called match takes the screen: its tournament becomes the selected card.
        if !matchClient.running, selectedID != target.id {
            picked = target.id
            keptClosed = []
            notice = nil
            recomputeLadderOnly()
        }
        if matchClient.seatInfo != target.match { matchClient.seatInfo = target.match }
        matchClient.start(tournamentID: target.id, matchID: target.up.matchId, hostPeerKey: target.match.hostPeerKey,
                          playerID: playerIDData, heroID: hero?.id ?? "")
    }

    /// Phase 5: runs, keeps or stops the match client's watch mode, while no match of mine runs. `RR_TOURNEY_WATCH=1`
    /// presses WATCH whenever the ladder offers it. Watching ends with the tournament (after the final's result is shown)
    /// and when the screen goes.
    private func updateWatch() {
        guard !matchClient.running else { return }
        if autoWatch, watchingID == nil, screenActive, ladder?.canWatch == true, let id = selectedID {
            AppLog.log("tourney: RR_TOURNEY_WATCH=1: WATCH \(id)")
            watchingID = id
        }
        guard let id = watchingID else {
            if matchClient.watching { matchClient.stop() }
            return
        }
        guard screenActive, let rules, let data = bootstrap?.status.tourneyData else { stopWatchingNow(); return }
        // The `done` document can arrive before the final's FINISHED: keep watching until it shows (or the host is quiet).
        let watched = matchClient.watching
        let stage = rules.stage(data, tournamentID: id)
        guard TourneyWatchGate.keep(running: stage == .running, cancelled: stage == .cancelled,
                                    phase: watched ? matchClient.core.feed?.phase : nil,
                                    hostQuietMs: watched ? matchClient.core.hostQuietMs : 0) else {
            AppLog.log("tourney: \(id) is not running any more: watching ends")
            stopWatchingNow()
            return
        }
        guard let host = rules.hostPeerKey(data, tournamentID: id), !host.isEmpty else { return }
        matchClient.watch(tournamentID: id, hostPeerKey: host, playerID: playerIDData, heroID: hero?.id ?? "")
    }

    /// The selected card changed under a called match: its status and ladder follow (no writes).
    private func recomputeLadderOnly() {
        guard let rules, let data = bootstrap?.status.tourneyData else { return }
        let now = selectedID.flatMap { rules.status(data, tournamentID: $0, myPlayerID: playerID, hasHero: hero != nil) }
        if now != status { status = now }
        let next = selectedID.flatMap { id in
            lobby.contains { $0.id == id && $0.stage != .registration } ? rules.ladder(data, tournamentID: id, myPlayerID: playerID) : nil
        }
        if next != ladder { ladder = next }
    }

    /// A DEMOTED entry (two others took its code first) rewrites itself with no code at once, keeping its place in line
    /// and following the selected hero, so it stays solo when a member of that team later leaves; the demoted line
    /// (from the shared rule) stays as the notice of the selected tournament. One with a write in flight waits for it.
    private func leaveFullTeams() {
        guard let rules, let data = bootstrap?.status.tourneyData else { return }
        let status = { (id: String) in rules.status(data, tournamentID: id, myPlayerID: self.playerID, hasHero: true) }
        for id in Tourney.Pick.codesToClear(live: liveEntryIDs(), inFlight: pending.inFlight,
                                            demoted: { status($0)?.teamState == .demoted }) {
            guard let who = hero.map(tourneyHero) ?? carriedHero(id) else { continue }
            if id == selectedID { say(status(id)?.teamLine) }
            write(id, hero: who, teamCode: "", withdrawn: false, label: "team was full: code cleared, solo")
        }
    }

    /// One hero per device: every live entry of this phone names the selected hero (call: the shelf is on the lobby,
    /// so the selected hero is the entered hero). An entry that names another is rewritten at once, keeping its place
    /// in line; one with a write in flight waits for it; with no hero selected the entries stay as they are. Runs on
    /// every look, so a hero changed on the shelf, at launch (`RR_HERO`) or while the documents were loading is caught.
    private func followHero() {
        guard let hero, let rules, let data = bootstrap?.status.tourneyData else { return }
        for id in liveEntryIDs() where !pending.inFlight(id) {
            // An entry from before this phone was updated (NEEDS_UPDATE, fix5 N1) is only withdrawn: a rewrite would carry
            // this build's versions and silently drop it from the host's count.
            if rules.status(data, tournamentID: id, myPlayerID: playerID, hasHero: true)?.state == .needsUpdate { continue }
            if let base = base(id), base.carries(heroID: hero.id, name: hero.name, heroClass: hero.classID, portraitID: hero.portraitID) {
                continue
            }
            write(id, hero: tourneyHero(hero), teamCode: nil, withdrawn: false, label: "hero \(hero.name)")
        }
    }

    private static func hex(_ data: Data) -> String { data.map { String(format: "%02x", $0) }.joined() }
    private static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }
}

/// The call alert (phase 5, Decision 9): one vibration and the YOU'RE UP sting (game sound); with SOUND OFF the system
/// notification sound still plays (macOS: the beep), so a call is always heard at the booth.
enum CallAlert {
    @MainActor
    static func play() {
        #if canImport(UIKit)
        UINotificationFeedbackGenerator().notificationOccurred(.warning)
        #endif
        if SoundPlayer.shared.stingAudible {
            SoundPlayer.shared.cue("sting.youre_up")
            return
        }
        #if canImport(UIKit)
        AudioServicesPlaySystemSound(1007)
        #elseif canImport(AppKit)
        NSSound.beep()
        #endif
    }
}
