import Foundation

// Swift views of C++ tournament registration, bracket and match decisions.

/// The host's format choice (wire words as `Tourney.Format`).
public enum TourneyFormatChoice: String, Sendable {
    case oneVOne = "1v1", twoVTwo = "2v2"

    public var wire: Tourney.Format { self == .oneVOne ? .oneVOne : .twoVTwo }
}

/// One row of the host's entrant list (Kotlin `HostRow`). `id` is the entry's player id.
public struct TourneyHostRow: Identifiable, Equatable, Sendable {
    public var id: String
    public var name: String
    public var classID: String
    public var portraitID: Int
    public var bot: Bool
    /// "" in 1v1; "Over the limit of 32" on an over-limit row.
    public var teamLine: String
    public var overLimit: Bool
    /// The class's name ("Hero" for an empty or unknown class, never the id).
    public var className: String
    /// Booth tiles (plan 2026-12-04 Task 6): in 2v2 the counted team the row plays in (its id, and "Vex & Mara"); "" with
    /// no counted team and in 1v1 (Kotlin `HostRow.teamId` / `teamName`).
    public var teamID: String
    public var teamName: String

    public init(id: String, name: String, classID: String, portraitID: Int, bot: Bool, teamLine: String, overLimit: Bool,
                className: String, teamID: String = "", teamName: String = "") {
        self.id = id; self.name = name; self.classID = classID; self.portraitID = portraitID; self.bot = bot
        self.teamLine = teamLine; self.overLimit = overLimit; self.className = className
        self.teamID = teamID; self.teamName = teamName
    }
}

/// Everything the host's registration screen and booth display show (Kotlin `HostBoard`).
public struct TourneyHostBoard: Equatable, Sendable {
    public var title: String
    /// The count and the fill line ("5 registered · 3 more fill a bracket of 8").
    public var countLine: String
    /// 2v2 only.
    public var teamsLine: String?
    /// 2v2 only.
    public var solosLine: String?
    /// The booth display's numbered steps.
    public var steps: [String]
    public var rows: [TourneyHostRow]
    /// START TOURNAMENT is enabled: the registration is open and the count is exactly a bracket size (`Ladder.canStart`).
    public var canStart: Bool
    /// Under START: the time estimate when `canStart`, else `startLocked`; nil with nobody registered and once started.
    public var startLine: String?

    public init(title: String, countLine: String, teamsLine: String?, solosLine: String?, steps: [String], rows: [TourneyHostRow],
                canStart: Bool = false, startLine: String? = nil) {
        self.title = title; self.countLine = countLine; self.teamsLine = teamsLine; self.solosLine = solosLine
        self.steps = steps; self.rows = rows; self.canStart = canStart; self.startLine = startLine
    }
}

/// A side of a ladder match (Kotlin `Side`).
public enum TourneySide: String, Sendable, Codable {
    case a = "A"
    case b = "B"
}

/// One match on a ladder (Kotlin `LadderMatch`). `a` / `b` are team names or "Winner of x / y" / "To be decided"; `next`
/// is the match to play now; `mine` is on this phone's path (always false on the host). `id` is the match id ("r1m0").
public struct TourneyLadderMatch: Identifiable, Equatable, Sendable, Codable {
    public var id: String
    public var a: String
    public var b: String
    public var winner: TourneySide?
    public var next: Bool
    public var mine: Bool
    /// The fight is on (the host's box gets the thick outline).
    public var live: Bool
    /// "UP" (called) or "LIVE", the shared rule's word; nil otherwise. `next` is then the match after it.
    public var tag: String?
    /// Phase 6: the done match's own line, "{a} beat {b} by forfeit" (shared `LadderMatch.line`); nil otherwise.
    public var line: String?
    /// Task 7 fix 1: the player ids of side A's / side B's members (one in 1v1, two in 2v2), in team order; empty while the
    /// side is undecided (Kotlin `LadderMatch.sideA` / `sideB`). The booth looks portraits up by them.
    public var sideA: [String]
    public var sideB: [String]

    public init(id: String, a: String, b: String, winner: TourneySide?, next: Bool, mine: Bool, live: Bool = false, tag: String? = nil,
                line: String? = nil, sideA: [String] = [], sideB: [String] = []) {
        self.id = id; self.a = a; self.b = b; self.winner = winner; self.next = next; self.mine = mine
        self.live = live; self.tag = tag; self.line = line; self.sideA = sideA; self.sideB = sideB
    }
}

/// One round of a ladder (Kotlin `LadderRound`): "ROUND n", the last one "FINAL".
public struct TourneyLadderRound: Equatable, Sendable, Codable {
    public var title: String
    public var matches: [TourneyLadderMatch]

    public init(title: String, matches: [TourneyLadderMatch]) { self.title = title; self.matches = matches }
}

/// What the host's ladder shows (Kotlin `HostLadder`). `championName` is nil until the final is played (show
/// `TourneyHostText.championTbd`); `nextLine` is nil once it is over.
public struct TourneyHostLadder: Equatable, Sendable, Codable {
    public var title: String
    public var nextLine: String?
    public var championName: String?
    public var rounds: [TourneyLadderRound]

    public init(title: String, nextLine: String?, championName: String?, rounds: [TourneyLadderRound]) {
        self.title = title; self.nextLine = nextLine; self.championName = championName; self.rounds = rounds
    }
}

/// The fixed words of the host's tournament screens (Kotlin `HostText`, `Registration.hostText`).
public struct TourneyHostText: Equatable, Sendable {
    public var modeRaid, modeTournament: String
    public var format, oneVOne, twoVTwo: String
    public var open, opening, entrants, bot: String
    public var remove, removeMessage, removeConfirm, removeKeep: String
    public var cancel, cancelTitle, cancelMessage, cancelConfirm, cancelKeep, cancelling, cancelFailed: String
    /// The booth display before OPEN REGISTRATION.
    public var idleTitle, idleLine: String
    /// In place of the Raid JOIN CODE in PVP TOURNAMENT mode (the Raid table takes no new seats then).
    public var raidPaused: String
    /// Under OPEN REGISTRATION after its write failed; why OPEN is greyed while Ditto isn't running.
    public var openFailed: String, openNoSync: String
    /// In place of the Raid JOIN CODE while the launch resolves the last registration (seats paused, fix6).
    public var raidStarting: String
    /// START (phase 3): the button, its question, the write's lines, the locked line, and the line after a press that
    /// found the bracket no longer full.
    public var start, startTitle, startMessage, startConfirm, startKeep, starting, startFailed, startLocked, notFullAnyMore: String
    /// The running and finished host: the ladder's heading, the champion slot and its "to be decided" line, CANCEL's
    /// message for a running tournament, and NEW TOURNAMENT.
    public var ladder, champion, championTbd, cancelRunningMessage, newTournament: String
    /// The match panel's two buttons (phase 4).
    public var nextMatch, startMatch: String
    /// The booth view's banner (phase 5): "Starting in {n}", "{name} wins!", the replay line. `{n}` / `{name}` are filled
    /// in by the view (seconds, a hero name).
    public var startingIn, boothWins, replayLine: String
    /// Phase 6 (the panel's FORFEIT / RESTART MATCH / CHANGE RESULT, the saving lines, the RESUME card). The FORFEIT
    /// question and message, the CHANGE RESULT sheet and its options' questions come filled in from the shared rule
    /// (`TourneyForfeitOffer`, `TourneyCorrectionSheet`); these are the fixed words around them. `winsByForfeit`: "{name}
    /// wins by forfeit" (the booth banner; `{name}` filled in by the view).
    public var forfeitConfirm, forfeitKeep: String
    public var restart, restartTitle, restartMessage, restartConfirm, restartKeep: String
    public var saving, stillSaving, winsByForfeit: String
    public var changeResult, changeConfirm, changeKeep: String
    public var resumeTitle, resume, resuming: String
    /// Task 6: the bracket box's spoken label, from the shared ladder words (`PhoneText.won`, `PhoneText.against`): "Vex,
    /// won, against Mara, LIVE".
    public var won, against: String
    /// Phase 7: the booth banner of a 2v2 match, "{team} win" / "{team} win by forfeit" (`{team}` "Vex & Mara", filled in
    /// by the view; shared `HostText.teamWins` / `teamWinsByForfeit`).
    public var teamWins, teamWinsByForfeit: String
    /// Protocol 13, the booth's ping graphs and pixel-art screens (shared `HostText`): the ping lines, the legend, the
    /// watching strip (`{n}` / `{cap}`, see `Registration.watchingStripLine`), the 2v2 slot's wait line and the champions
    /// screen (`championsLine`: `{team}` / `{other}`, see `Ladder.championsLine`).
    public var pingNotLinked, pingBluetooth, pingBusy, pingBot, pingLegend: String
    public var watchingStrip, waitingForPartner, championsTitle, championsLine: String
    /// Task 6 fix 1: the live stage's "MATCH {n}" (`{n}` from `TourneyHostRules.matchNumber`, shared `HostText.matchTitle`).
    public var matchTitle: String
    /// Task 7: the tag on the winning side of a played match on the booth's bracket, "WIN" (shared `HostText.bracketWin`).
    public var bracketWin: String
    /// The champion screen's title for one champion (1v1), "CHAMPION" (shared `HostText.championTitle`; 2v2 uses
    /// `championsTitle`).
    public var championTitle: String

    public init(modeRaid: String, modeTournament: String, format: String, oneVOne: String, twoVTwo: String,
                open: String, opening: String, entrants: String, bot: String,
                remove: String, removeMessage: String, removeConfirm: String, removeKeep: String,
                cancel: String, cancelTitle: String, cancelMessage: String, cancelConfirm: String, cancelKeep: String,
                cancelling: String, cancelFailed: String, idleTitle: String, idleLine: String, raidPaused: String,
                openFailed: String, openNoSync: String, raidStarting: String,
                start: String, startTitle: String, startMessage: String, startConfirm: String, startKeep: String,
                starting: String, startFailed: String, startLocked: String, notFullAnyMore: String,
                ladder: String, champion: String, championTbd: String, cancelRunningMessage: String,
                newTournament: String, nextMatch: String, startMatch: String,
                startingIn: String, boothWins: String, replayLine: String,
                forfeitConfirm: String, forfeitKeep: String,
                restart: String, restartTitle: String, restartMessage: String, restartConfirm: String, restartKeep: String,
                saving: String, stillSaving: String, winsByForfeit: String,
                changeResult: String, changeConfirm: String, changeKeep: String,
                resumeTitle: String, resume: String, resuming: String, won: String, against: String,
                teamWins: String, teamWinsByForfeit: String,
                pingNotLinked: String, pingBluetooth: String, pingBusy: String, pingBot: String, pingLegend: String,
                watchingStrip: String, waitingForPartner: String, championsTitle: String, championsLine: String,
                matchTitle: String, bracketWin: String, championTitle: String) {
        self.matchTitle = matchTitle; self.bracketWin = bracketWin; self.championTitle = championTitle
        self.pingNotLinked = pingNotLinked; self.pingBluetooth = pingBluetooth; self.pingBusy = pingBusy
        self.pingBot = pingBot; self.pingLegend = pingLegend
        self.watchingStrip = watchingStrip; self.waitingForPartner = waitingForPartner
        self.championsTitle = championsTitle; self.championsLine = championsLine
        self.won = won; self.against = against
        self.teamWins = teamWins; self.teamWinsByForfeit = teamWinsByForfeit
        self.forfeitConfirm = forfeitConfirm; self.forfeitKeep = forfeitKeep
        self.restart = restart; self.restartTitle = restartTitle; self.restartMessage = restartMessage
        self.restartConfirm = restartConfirm; self.restartKeep = restartKeep
        self.saving = saving; self.stillSaving = stillSaving; self.winsByForfeit = winsByForfeit
        self.changeResult = changeResult; self.changeConfirm = changeConfirm; self.changeKeep = changeKeep
        self.resumeTitle = resumeTitle; self.resume = resume; self.resuming = resuming
        self.modeRaid = modeRaid; self.modeTournament = modeTournament
        self.format = format; self.oneVOne = oneVOne; self.twoVTwo = twoVTwo
        self.open = open; self.opening = opening; self.entrants = entrants; self.bot = bot
        self.remove = remove; self.removeMessage = removeMessage; self.removeConfirm = removeConfirm; self.removeKeep = removeKeep
        self.cancel = cancel; self.cancelTitle = cancelTitle; self.cancelMessage = cancelMessage
        self.cancelConfirm = cancelConfirm; self.cancelKeep = cancelKeep; self.cancelling = cancelling; self.cancelFailed = cancelFailed
        self.idleTitle = idleTitle; self.idleLine = idleLine; self.raidPaused = raidPaused
        self.openFailed = openFailed; self.openNoSync = openNoSync; self.raidStarting = raidStarting
        self.start = start; self.startTitle = startTitle; self.startMessage = startMessage; self.startConfirm = startConfirm
        self.startKeep = startKeep; self.starting = starting; self.startFailed = startFailed; self.startLocked = startLocked
        self.notFullAnyMore = notFullAnyMore
        self.ladder = ladder; self.champion = champion; self.championTbd = championTbd
        self.cancelRunningMessage = cancelRunningMessage; self.newTournament = newTournament
        self.nextMatch = nextMatch; self.startMatch = startMatch
        self.startingIn = startingIn; self.boothWins = boothWins; self.replayLine = replayLine
    }
}

public extension TourneyLadderMatch {
    /// Task 6 (ruling e): the box read aloud as it is drawn: both names with the shared `won` after the winner (the gold
    /// name), the shared `against` between them, then the shared tag ("UP" / "LIVE") and the done match's line ("Mara
    /// beat Vex by forfeit"). Every word comes from the shared ladder rule; only commas join them.
    func spoken(won: String, against: String) -> String {
        let a = winner == .a ? "\(self.a), \(won)" : self.a
        let b = winner == .b ? "\(self.b), \(won)" : self.b
        return ["\(a) \(against) \(b)", tag, line].compactMap { $0 }.joined(separator: ", ")
    }
}

/// The shared registration rule as the host needs it. Every call reads one `TourneyData` (the adapter parses each
/// version once) and never throws.
public protocol TourneyHostRules: AnyObject {
    /// The balance version this build plays (`Balance.version`): the tournament's `rules`.
    var rulesVersion: Int { get }
    /// The host board for `tournamentID`; nil while there is no such document in `data`.
    func board(_ data: TourneyData, tournamentID: String) -> TourneyHostBoard?
    /// The tournament document as read back (no `removed`: only `Tourney.removalDocument` writes it), so a relaunch
    /// rewrites what is there; nil while there is no such document in `data`.
    func tournament(_ data: TourneyData, tournamentID: String) -> Tourney.TournamentDoc?
    /// `count` team codes no entry of the tournament carries now and that differ from each other (the shared
    /// `Registration.newTeamCode`), for the host's test bots; [] while there is no such document in `data`.
    func newTeamCodes(_ data: TourneyData, tournamentID: String, count: Int, seed: Int64) -> [String]
    /// The host screens' fixed words.
    var hostText: TourneyHostText { get }
    /// The line shown while the saved registration is unresolved (`Registration.hostLaunchLine`); nil when `.ready`.
    func launchLine(_ state: TournamentHost.LaunchState) -> String?
    /// Why the RAID | PVP TOURNAMENT switch is greyed out (`Registration.modeLockLine`); nil when it isn't.
    /// `tournamentRunning`: the host's tournament has started ("Cancel the tournament first").
    func modeLockLine(registrationOpen: Bool, raidTableInUse: Bool, inRaid: Bool, launch: TournamentHost.LaunchState,
                      tournamentRunning: Bool) -> String?
    /// Why OPEN REGISTRATION is greyed out by the Raid table, or by Ditto not running (`Registration.openLockLine`); nil
    /// when it isn't.
    func openLockLine(raidTableInUse: Bool, syncRunning: Bool) -> String?
    /// The REMOVE question ("Remove Vex from the tournament?").
    func removeTitle(_ name: String) -> String

    // Phase 3: START, the ladder, test results (shared `Ladder`).

    /// The host's ladder of a running or finished tournament (`Ladder.host`); nil before START, while there is no such
    /// document in `data`, or when its bracket can't be read whole.
    func ladder(_ data: TourneyData, tournamentID: String) -> TourneyHostLadder?
    /// The entrant rows of a running or finished tournament from its frozen bracket (`Ladder.hostRows`: frozen name,
    /// class, portrait, bot tag, the 2v2 drawn or prebuilt team; never the live entries, never over the limit); [] before
    /// START, while there is no such document in `data`, or when its bracket can't be read whole.
    func hostRows(_ data: TourneyData, tournamentID: String) -> [TourneyHostRow]
    /// The document's `status` as read back; nil while there is no such document in `data`.
    func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status?
    /// What START freezes (`Ladder.freeze` over the registration in `data`); nil when the bracket is not full any more
    /// (or the tournament is not a registration). 1v1 has no `teams` (a team is its player).
    func freeze(_ data: TourneyData, tournamentID: String) -> Tourney.Start?
    /// The next `count` test results (-1 = all) in play order (`Ladder.testAdvance`): the changed matches and, when the
    /// final was recorded, the champion; nil when nothing was recorded.
    func testAdvance(_ data: TourneyData, tournamentID: String, count: Int, botsWin: Bool) -> Tourney.Result?

    // Phase 4: match play (shared `Match`; 2v2 too since phase 7). Every change is a `Tourney.Result` written with
    // `Tourney.resultDocument`, as a test result; every one is nil when the rule refuses it, while there is no such
    // document in `data`, or when its bracket can't be read whole.

    /// The match that is `called` or `live` now (at most one); nil when none is.
    func activeMatch(_ data: TourneyData, tournamentID: String) -> TourneyActiveMatch?
    /// Every seat of `matchID` in slot order (`Match.seats`): 2 in 1v1, 4 in 2v2 (side A's members, then side B's), each
    /// with its team; nil unless both sides are known and whole.
    func matchSeats(_ data: TourneyData, tournamentID: String, matchID: String) -> [TourneyMatchSeat]?
    /// The seed the host picks the match's stage with (`Match.stageSeed`, never negative).
    func stageSeed(_ data: TourneyData, tournamentID: String, matchID: String) -> Int?
    /// `.fighter` only when `playerID` is seated in the called or live match (`Match.role`).
    func role(_ data: TourneyData, tournamentID: String, playerID: String) -> TourneyMatchRole
    /// NEXT MATCH: the next match becomes `called` (`Match.call`).
    func call(_ data: TourneyData, tournamentID: String) -> Tourney.Result?
    /// START MATCH: `called` → `live` (`Match.goLive`).
    func goLive(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result?
    /// REPLAY (a tie): `live` → `called` (`Match.replay`).
    func replay(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result?
    /// The result of a live match, `winnerTeam` 0 = side A, 1 = side B (`Match.played`; a team in both formats): the
    /// changed matches and the champion on the final.
    func played(_ data: TourneyData, tournamentID: String, matchID: String, winnerTeam: Int) -> Tourney.Result?
    /// A host relaunch: every `live` match back to `called` (`Match.relaunch`); nil when none is live.
    func relaunch(_ data: TourneyData, tournamentID: String) -> Tourney.Result?
    /// The host's match panel (`Match.host`). `seats`: the engine's state of each seat of the called or live match
    /// (ready, connected, the no-show clock); `live`: the host engine's match, nil before START MATCH; `restarted`:
    /// RESTART MATCH landed and START MATCH is not pressed yet; `saving`: a staff write is landing. Nil when nothing is
    /// left to play.
    func matchPanel(_ data: TourneyData, tournamentID: String, seats: [TourneySeatState], live: TourneyMatchLive?,
                    lastMatchID: String?, restarted: Bool, saving: TourneySavingState?) -> TourneyHostMatchPanel?

    // Phase 6: when things go wrong (shared `Match`; 2v2 too since phase 7).

    /// The bracket match `matchID` as read back now (`Ladder.bracketOf`); nil when unknown or unreadable.
    func bracketMatch(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Match?
    /// FORFEIT: team `loserTeam` (in 2v2 the whole team) of the called or live match forfeits (`Match.forfeit`); the
    /// champion on the final.
    func forfeit(_ data: TourneyData, tournamentID: String, matchID: String, loserTeam: Int) -> Tourney.Result?
    /// RESTART MATCH: `live` → `called` (`Match.restart`).
    func restart(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result?
    /// CHANGE RESULT of a done match whose fed match hasn't started (`Match.correct`); `team` the winning side, nil = PLAY AGAIN
    /// (`reopen` on the final); `how` `.forfeit` only for a staff FORFEIT overwriting a written result.
    func correct(_ data: TourneyData, tournamentID: String, matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result?
    /// The CHANGE RESULT sheet for `matchID` (`Match.correctionSheet`); nil unless it can be corrected.
    func correctionSheet(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyCorrectionSheet?
    /// The RESUME card of a running tournament found at relaunch (`Ladder.resumeCard`); nil once it has a champion, while
    /// there is no such document in `data`, or when its bracket can't be read whole.
    func resumeCard(_ data: TourneyData, tournamentID: String) -> TourneyResumeCard?

    // Phase 5: watching (shared `Match.canWatch`, `Watch.hitLine`).

    /// Whether `playerID` may watch: a frozen person entrant of the running tournament who is not seated in the called
    /// or live match (`Match.canWatch`); false while there is no such document or its bracket can't be read whole.
    func canWatch(_ data: TourneyData, tournamentID: String, playerID: String) -> Bool
    /// The neutral line for one watched hit (`Watch.hitLine` with the shared `Watch.text`), names by hero name; for a
    /// partner card (`hit.assist`, phase 7) `Watch.assistLine`. Phase 7: `aimedName` the hero a Guard Ally covered
    /// (`hit.aimed`; nil otherwise).
    func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String
    /// Phase 7: a team's name from its heroes' names, "Vex & Mara" (`TeamName.of`).
    func teamName(_ names: [String]) -> String
    /// Booth (plan 2026-12-04 Task 6 fix 1): a match's 1-based place in its round from its id ("r2m1" → 2), for the
    /// stage's "MATCH {n}" (`Ladder.matchNumber`); nil for an id not in that form.
    func matchNumber(_ matchID: String) -> Int?
    /// Booth (Task 7): the champions screen's line, "{team} beat {other} in the final" (`Ladder.championsLine`, the
    /// final's winner first); nil until the tournament is done, and while its bracket can't be read whole.
    func championsLine(_ data: TourneyData, tournamentID: String) -> String?
}

// MARK: - Match play (phase 4): the snapshots live in RRFormat `TourneyMatchModel.swift` (the match engine's core is there).

/// This phone's match is called (`live` false: "…is next. Stay close to the booth.") or live ("…is on.") (Kotlin
/// `PhoneUp`).
public struct TourneyPhoneUp: Equatable, Sendable, Codable {
    public var matchId: String
    public var live: Bool
    public var line: String

    public init(matchId: String, live: Bool, line: String) { self.matchId = matchId; self.live = live; self.line = line }
}

// MARK: - The phone (Task 7)

/// Where this phone's entry stands in one tournament (Kotlin `EntryState`).
public enum TourneyEntryState: String, Sendable, Codable {
    case notRegistered = "NOT_REGISTERED"
    case registered = "REGISTERED"
    case full = "FULL"
    case removed = "REMOVED"
    case needsUpdate = "NEEDS_UPDATE"
    case closed = "CLOSED"
}
/// A 2v2 entry's team (Kotlin `TeamState`); `.none` in 1v1.
/// `.partnerOnWaitingList`: counted, but the code's only other taker is over the limit of 32 (the code is not joinable).
public enum TourneyTeamState: String, Sendable, Codable {
    case none = "NONE"
    case team = "TEAM"
    case waitingForPartner = "WAITING_FOR_PARTNER"
    case solo = "SOLO"
    case demoted = "DEMOTED"
    case partnerOnWaitingList = "PARTNER_ON_WAITING_LIST"
}
/// A typed team code checked before it is written (Kotlin `JoinCheck`).
public enum TourneyJoinCheck: String, Sendable, Codable {
    case ok = "OK"
    case badCode = "BAD_CODE"
    case noSuchTeam = "NO_SUCH_TEAM"
    case teamFull = "TEAM_FULL"
    case ownTeam = "OWN_TEAM"
}

/// One card in the phone's tournament lobby (Kotlin `LobbyItem`). `id` is the tournament id. `line`: the count with
/// its fill line, or "Needs update" when not joinable; the fill is on the card only, never repeated under it.
public struct TourneyLobbyItem: Identifiable, Equatable, Sendable {
    public var id: String
    public var format: TourneyFormatChoice
    public var title: String
    public var place: String
    public var line: String
    public var joinable: Bool
    /// This phone has a live entry in it.
    public var mine: Bool
    /// `.registration` (join it), `.running` or `.done` (the card opens the ladder; never joinable).
    public var stage: Tourney.Status

    public init(id: String, format: TourneyFormatChoice, title: String, place: String, line: String, joinable: Bool, mine: Bool,
                stage: Tourney.Status = .registration) {
        self.id = id; self.format = format; self.title = title; self.place = place; self.line = line
        self.joinable = joinable; self.mine = mine; self.stage = stage
    }
}

/// What the phone shows about its own entry in one tournament (Kotlin `PhoneStatus`, after `Registration.withHero`).
public struct TourneyPhoneStatus: Equatable, Sendable, Codable {
    public var state: TourneyEntryState
    public var teamState: TourneyTeamState
    public var line: String
    public var teamLine: String?
    /// The code to show (team or waiting for a partner), else "".
    public var teamCode: String
    public var canRegister: Bool
    public var canWithdraw: Bool
    public var canLeaveTeam: Bool
    /// 2v2: JOIN A TEAM (before registering, and while solo, waiting or demoted; never in a team).
    public var canPickTeam: Bool
    /// 2v2: PLAY SOLO (as `canPickTeam`, but not while already solo).
    public var canPlaySolo: Bool
    /// 2v2: CREATE A TEAM (as `canPickTeam`, but not while waiting: a new code would replace the one given out).
    public var canCreateTeam: Bool

    public init(state: TourneyEntryState, teamState: TourneyTeamState, line: String, teamLine: String?, teamCode: String,
                canRegister: Bool, canWithdraw: Bool, canLeaveTeam: Bool, canPickTeam: Bool = false, canPlaySolo: Bool = false,
                canCreateTeam: Bool = false) {
        self.state = state; self.teamState = teamState; self.line = line; self.teamLine = teamLine; self.teamCode = teamCode
        self.canRegister = canRegister; self.canWithdraw = canWithdraw; self.canLeaveTeam = canLeaveTeam
        self.canPickTeam = canPickTeam; self.canPlaySolo = canPlaySolo; self.canCreateTeam = canCreateTeam
    }
}

/// What a phone writes about its hero (Kotlin `EntryHero`).
public struct TourneyHero: Equatable, Sendable {
    public var heroID: String
    public var name: String
    public var classID: String
    public var portraitID: Int
    public var peerKey: String
    public var deviceCode: String

    public init(heroID: String, name: String, classID: String, portraitID: Int, peerKey: String, deviceCode: String) {
        self.heroID = heroID; self.name = name; self.classID = classID; self.portraitID = portraitID
        self.peerKey = peerKey; self.deviceCode = deviceCode
    }
}

/// The fixed words of the phone's tournament lobby (Kotlin `PhoneText`, `Registration.phoneText`).
public struct TourneyPhoneText: Equatable, Sendable {
    public var heading, empty, register, withdraw, noHero, writeFailed: String
    /// 2v2: the team buttons, the code field's placeholder and spoken label, the line under a waiting code.
    public var createTeam, joinTeam, playSolo, leaveTeam, codeLabel, codeAccessibility, giveCode: String
    /// The ladder screen's headings: "LADDER", "YOUR PATH", "ALL MATCHES", and the next match's tag "Up next".
    public var ladder, yourPath, allMatches, upNext, against, won: String
    /// Phase 4, the match screen: "YOU'RE UP", "Connecting to the host…", "Ready. The host starts the match.",
    /// "Starting in {n}", "You won!", "You lost.", "A tie. The match will be replayed." (`upCalled` / `upLive` /
    /// `nowPlaying` reach the phone filled in, as `TourneyPhoneUp.line` and `TourneyPhoneLadder.nowLine`).
    public var youreUp, connecting, readyWait, startingIn, youWon, youLost, replayed: String
    /// Phase 5, watching: "WATCH", "STOP WATCHING", the full and waiting lines, "Watching: {a} against {b}" (the hand's
    /// row) and "{name} wins!"; `{a}` / `{b}` / `{name}` are hero names, filled in by the phone.
    public var watch, stopWatching, watchFull, watchWaiting, watchingRow, watchWins: String
    /// Final fix wave, M5: "a card" (a watched hit's card the catalog doesn't know) and "Stop watching" (Back's label
    /// while watching), shared text as on Android.
    public var aCard, stopWatchingLabel: String
    /// Phase 6 (Decision 7): a forfeit's result, "You win: {name} forfeited." / "This match went to {name} by forfeit."
    /// (`{name}` the opponent), and the watched one, "{name} wins by forfeit" (shared `Watch.text`).
    public var youWonForfeit, youLostForfeit, winsByForfeit: String
    /// Phase 7: a watched 2v2 result, "{team} win" / "{team} win by forfeit" (shared `PhoneText.teamWins`, `Watch.text`).
    public var teamWins, teamWinsByForfeit: String
    /// Phase 7 (Task 6), the 2v2 duel: the screen-reader action "Cast {card} on {name}" and the guard's chip "GUARDED"
    /// (shared `TeamDuel.text`).
    public var castOn, guardedChip: String

    public init(heading: String, empty: String, register: String, withdraw: String, noHero: String, writeFailed: String,
                createTeam: String, joinTeam: String, playSolo: String, leaveTeam: String,
                codeLabel: String, codeAccessibility: String, giveCode: String,
                ladder: String, yourPath: String, allMatches: String, upNext: String, against: String, won: String,
                youreUp: String, connecting: String, readyWait: String, startingIn: String, youWon: String, youLost: String,
                replayed: String, watch: String, stopWatching: String, watchFull: String, watchWaiting: String,
                watchingRow: String, watchWins: String, aCard: String, stopWatchingLabel: String,
                youWonForfeit: String = "", youLostForfeit: String = "", winsByForfeit: String = "",
                teamWins: String = "", teamWinsByForfeit: String = "", castOn: String = "", guardedChip: String = "") {
        self.castOn = castOn; self.guardedChip = guardedChip
        self.teamWins = teamWins; self.teamWinsByForfeit = teamWinsByForfeit
        self.youWonForfeit = youWonForfeit; self.youLostForfeit = youLostForfeit; self.winsByForfeit = winsByForfeit
        self.aCard = aCard; self.stopWatchingLabel = stopWatchingLabel
        self.watch = watch; self.stopWatching = stopWatching; self.watchFull = watchFull; self.watchWaiting = watchWaiting
        self.watchingRow = watchingRow; self.watchWins = watchWins
        self.youreUp = youreUp; self.connecting = connecting; self.readyWait = readyWait; self.startingIn = startingIn
        self.youWon = youWon; self.youLost = youLost; self.replayed = replayed
        self.won = won; self.against = against; self.ladder = ladder; self.yourPath = yourPath; self.allMatches = allMatches; self.upNext = upNext
        self.heading = heading; self.empty = empty; self.register = register; self.withdraw = withdraw
        self.noHero = noHero; self.writeFailed = writeFailed
        self.createTeam = createTeam; self.joinTeam = joinTeam; self.playSolo = playSolo; self.leaveTeam = leaveTeam
        self.codeLabel = codeLabel; self.codeAccessibility = codeAccessibility; self.giveCode = giveCode
    }
}

/// Where this phone stands on a started tournament's ladder (Kotlin `LadderState`).
public enum TourneyLadderState: String, Sendable, Codable {
    case inBracket = "IN"
    case out = "OUT"
    case champion = "CHAMPION"
    case notIn = "NOT_IN"
    case over = "OVER"
}

/// What a phone's ladder shows (Kotlin `PhoneLadder`). `line` is the headline ("Your next match: round 2 against Mara, 3
/// matches from now"); `path` is this phone's matches in play order; `rounds` is every match.
public struct TourneyPhoneLadder: Equatable, Sendable, Codable {
    public var state: TourneyLadderState
    public var line: String
    public var partnerLine: String?
    public var nextLine: String?
    public var championLine: String?
    public var path: [TourneyLadderMatch]
    public var rounds: [TourneyLadderRound]
    /// Phase 4: this phone's match is called or live (YOU'RE UP); nil otherwise.
    public var up: TourneyPhoneUp?
    /// Phase 4: "Now playing: Vex against Mara" while someone else's match is live; nil otherwise.
    public var nowLine: String?
    /// Phase 5: WATCH shows (a match is called or live, mine is not, and this phone may watch: `Match.canWatch`).
    public var canWatch: Bool

    public init(state: TourneyLadderState, line: String, partnerLine: String?, nextLine: String?, championLine: String?,
                path: [TourneyLadderMatch], rounds: [TourneyLadderRound], up: TourneyPhoneUp? = nil, nowLine: String? = nil,
                canWatch: Bool = false) {
        self.state = state; self.line = line; self.partnerLine = partnerLine; self.nextLine = nextLine
        self.championLine = championLine; self.path = path; self.rounds = rounds; self.up = up; self.nowLine = nowLine
        self.canWatch = canWatch
    }
}

/// The shared registration rule as a phone needs it (adapter: `SharedTourneyPhoneRules` in RuneRaidPlayerApp.swift).
/// Every call reads one `TourneyData` (the adapter parses each version once), uses this build's balance version and
/// `StreamHub.protocolVersion`, and never throws.
public protocol TourneyPhoneRules: AnyObject {
    /// The balance version this build plays (`Balance.version`).
    var rulesVersion: Int { get }
    /// The open tournaments this phone may see, newest first (`Registration.lobby`). `inPresence`: peer keys in
    /// Ditto's presence graph.
    func lobby(_ data: TourneyData, myPlayerID: String, inPresence: Set<String>, nowMs: Int64) -> [TourneyLobbyItem]
    /// This phone's entry in `tournamentID` (`Registration.status`, then `withHero`); nil while there is no such
    /// document in `data`.
    func status(_ data: TourneyData, tournamentID: String, myPlayerID: String, hasHero: Bool) -> TourneyPhoneStatus?
    /// A typed team code (`Registration.joinCheck`) and its line (`joinLine`, nil for OK and OWN_TEAM).
    func joinCheck(_ data: TourneyData, tournamentID: String, typed: String, myPlayerID: String) -> (TourneyJoinCheck, String?)
    /// A team code no entry of the tournament carries now (`Registration.newTeamCode`); "" while there is no such
    /// document in `data`.
    func newTeamCode(_ data: TourneyData, tournamentID: String, seed: Int64) -> String
    /// The full entry this phone writes (`Registration.nextEntry`). `previous`: this phone's last entry in the
    /// tournament, its own write not read back yet or else the observer's (`Tourney.PendingEntries.previous`).
    /// `teamCode` nil keeps the previous live entry's code (a hero change). `data`: the documents this phone sees, which
    /// clamp the phone's clock (never below the tournament's `createdAt`, never before an entry already seen).
    /// `createsTeam`: CREATE A TEAM wrote this code (the entry is its `teamCreator`).
    func nextEntry(_ data: TourneyData, previous: Tourney.EntryDoc?, tournamentID: String, myPlayerID: String, hero: TourneyHero,
                   teamCode: String?, withdrawn: Bool, createsTeam: Bool, nowMs: Int64) -> Tourney.EntryDoc
    /// The team code field as typed (`Registration.typedCode`): upper-cased, letters only, at most 4.
    func typedCode(_ raw: String) -> String
    /// This phone's entry document in `tournamentID` as read back (any state), or nil.
    func myEntry(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> Tourney.EntryDoc?
    /// The lobby's fixed words.
    var phoneText: TourneyPhoneText { get }
    /// The ladder of a started tournament as this phone sees it (`Ladder.phone`); nil before START, while there is no such
    /// document in `data`, or when its bracket can't be read whole.
    func ladder(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> TourneyPhoneLadder?
    /// The document's `status` as read back; nil while there is no such document in `data`.
    func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status?
    /// Phase 4: a called or live match of `tournamentID` as the match client needs it (`Match.seats` with each
    /// entrant's portrait, the host's peer key now); nil when the bracket can't be read or the match has no seats.
    func match(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyPhoneMatch?
    /// Phase 6 (Decision 7): my last match as the booth changed it between two looks at the documents
    /// (`PhoneLadder.correctionLine`): "The booth changed your last result: {a} beat {b}." or "The booth will replay your
    /// last match."; nil for no change, no `before`, or a bracket that can't be read.
    func correctionLine(before: TourneyData?, now: TourneyData, tournamentID: String, myPlayerID: String) -> String?

    // Phase 5: watching (shared `Watch.hitLine`).

    /// The tournament document's `hostPeerKey` (where WATCH connects); nil while there is no such document in `data`.
    func hostPeerKey(_ data: TourneyData, tournamentID: String) -> String?
    /// The neutral line for one watched hit (`Watch.hitLine` with the shared `Watch.text`), names by hero name; phase 7:
    /// a partner card's (`hit.assist`) `Watch.assistLine`, and `aimedName` the hero a Guard Ally covered (`hit.aimed`).
    func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String
    /// Phase 7: a team's name from its heroes' names, "Vex & Mara" (`TeamName.of`).
    func teamName(_ names: [String]) -> String
}

/// What the phone's match client needs of its called or live match (phase 4): where the host is, and who sits where.
public struct TourneyPhoneMatch: Equatable, Sendable {
    /// The tournament document's `hostPeerKey` (a relaunched host rewrites it).
    public var hostPeerKey: String
    /// Slot 0 = side A; names are the frozen hero names.
    public var seats: [TourneyMatchSeat]
    /// Each seat's portrait, by player id (frozen entrants).
    public var portraits: [String: Int]
    /// The team (side) that won once the match is `done` in the document (0 = side A), else nil (`Match.winnerTeam`; Task 8
    /// Bug 3: the phone shows it when the stream's FINISHED never came).
    public var winnerTeam: Int?
    /// Phase 6: the document says the done match was won by a staff FORFEIT (`how: "forfeit"`).
    public var forfeit: Bool

    public init(hostPeerKey: String, seats: [TourneyMatchSeat], portraits: [String: Int], winnerTeam: Int? = nil, forfeit: Bool = false) {
        self.hostPeerKey = hostPeerKey; self.seats = seats; self.portraits = portraits; self.winnerTeam = winnerTeam
        self.forfeit = forfeit
    }

    /// The document's result (`TourneyResult`), nil until the match is done.
    public var result: TourneyResult? { winnerTeam.map { TourneyResult(winnerTeam: $0, forfeit: forfeit) } }
}
