import Foundation

private extension RuleValue {
    func decode<T: Decodable>(_ type: T.Type = T.self) -> T {
        do { return try JSONDecoder().decode(T.self, from: Data(json.utf8)) }
        catch { preconditionFailure("Invalid native tournament value for \(T.self): \(error)") }
    }
    static func encode<T: Encodable>(_ value: T) -> Any {
        let data = try! JSONEncoder().encode(value)
        return try! JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
    }
}

private final class NativeTournament {
    static let hostWords = NativeGame.event("words", ["host": true])
    static let phoneWords = NativeGame.event("words", ["host": false])
    static let watchWords = NativeGame.event("watchWords")
    static let teamWords = NativeGame.event("teamDuelWords")
    struct Parsed {
        let data: TourneyData, tournaments: [RuleValue], entries: [RuleValue]
        func tournament(_ id: String) -> RuleValue? { tournaments.first { $0.tournamentId.string == id } }
        func view(_ id: String) -> RuleValue? {
            tournament(id).map { NativeGame.event("view", ["t": $0.raw, "entries": entries.map(\.raw)]) }
        }
        func bracket(_ id: String) -> RuleValue? {
            tournament(id).flatMap { NativeGame.event("bracket", ["t": $0.raw]).optional }
        }
    }
    private let lock = NSLock()
    private var cached: [Parsed] = []
    private var skipped = Set<String>()
    func parse(_ data: TourneyData) -> Parsed {
        if let prior = lock.withLock({ cached.first { $0.data == data } }) { return prior }
        func read(_ texts: [String], _ op: String, _ collection: String) -> [RuleValue] {
            texts.compactMap { text in
                let raw = RuleValue.parse(text)
                if let raw, let value = NativeGame.event(op, ["raw": raw.raw]).optional { return value }
                let id = raw?["_id"].json ?? "?"
                if lock.withLock({ skipped.insert(collection + " " + id).inserted }) {
                    AppLog.log("tourney: skipped " + collection + " " + id, level: .warning)
                }
                return nil
            }
        }
        let parsed = Parsed(data: data, tournaments: read(data.tournaments, "tournamentDoc", Tourney.Collections.tournaments),
                            entries: read(data.entries, "entryDoc", Tourney.Collections.entries))
        lock.withLock {
            cached = Array(([parsed] + cached.filter { $0.data.version != data.version }).sorted { $0.data.version > $1.data.version }.prefix(2))
        }
        return parsed
    }

    static func watchLine(_ h: TourneyWatchHit, _ caster: String, _ target: String, _ card: String, _ aimed: String?) -> String {
        NativeGame.event(h.assist == nil ? "hitLine" : "assistLine", ["hit": h.assist.map(RuleValue.encode) ?? RuleValue.encode(h),
            "casterName": caster, "targetName": target, "cardName": card, "aimedName": aimed as Any]).text
    }
    static func seats(_ bracket: RuleValue, _ match: String) -> [TourneyMatchSeat]? {
        NativeGame.event("seats", ["b": bracket.raw, "match": match]).optional?.list.map { s in
            TourneyMatchSeat(slot: s.slot.int, playerId: s.playerId.text, name: s.name.text, heroClass: s.heroClass.text,
                             portraitId: Int(s.portraitId.text) ?? 0, bot: s.bot.flag, team: s.team.int)
        }
    }
    static func codes(_ p: Parsed, _ id: String, _ seed: Int64, _ count: Int) -> [String] {
        guard let t = p.tournament(id) else { return [] }
        return NativeGame.event("newCodes", ["t": t.raw, "entries": p.entries.map(\.raw), "count": count, "seed": seed]).strings
    }
}

public final class SharedTourneyPhoneRules: TourneyPhoneRules {
    private let store = NativeTournament()
    public init() {}
    public var rulesVersion: Int { NativeGame.base.version.int }

    public func lobby(_ data: TourneyData, myPlayerID: String, inPresence: Set<String>, nowMs: Int64) -> [TourneyLobbyItem] {
        let p = store.parse(data)
        return NativeGame.event("lobby", ["tournaments": p.tournaments.map(\.raw), "entries": p.entries.map(\.raw), "player": myPlayerID,
            "peers": Array(inPresence), "rules": rulesVersion, "protocol": StreamHub.protocolVersion, "now": nowMs]).list.map { i in
            TourneyLobbyItem(id: i.tournamentId.text, format: i.format.text == "TWO_V_TWO" ? .twoVTwo : .oneVOne, title: i.title.text,
                place: i.place.text, line: i.line.text, joinable: i.joinable.flag, mine: i.mine.flag, stage: Tourney.Status(rawValue: i.stage.text.lowercased())!)
        }
    }
    public func status(_ data: TourneyData, tournamentID: String, myPlayerID: String, hasHero: Bool) -> TourneyPhoneStatus? {
        guard let view = store.parse(data).view(tournamentID) else { return nil }
        let s = NativeGame.event("status", ["view": view.raw, "player": myPlayerID, "rules": rulesVersion,
            "protocol": StreamHub.protocolVersion, "balance": NativeGame.base.raw])
        return NativeGame.event("withHero", ["status": s.raw, "hasHero": hasHero]).decode()
    }
    public func joinCheck(_ data: TourneyData, tournamentID: String, typed: String, myPlayerID: String) -> (TourneyJoinCheck, String?) {
        let check = store.parse(data).view(tournamentID).map {
            NativeGame.event("joinCheck", ["view": $0.raw, "code": typed, "player": myPlayerID]).text
        } ?? "NO_SUCH_TEAM"
        return (TourneyJoinCheck(rawValue: check)!, NativeGame.event("joinLine", ["check": check]).string)
    }
    public func newTeamCode(_ data: TourneyData, tournamentID: String, seed: Int64) -> String {
        NativeTournament.codes(store.parse(data), tournamentID, seed, 1).first ?? ""
    }
    public func nextEntry(_ data: TourneyData, previous: Tourney.EntryDoc?, tournamentID: String, myPlayerID: String, hero: TourneyHero,
                          teamCode: String?, withdrawn: Bool, createsTeam: Bool, nowMs: Int64) -> Tourney.EntryDoc {
        let profile: [String: Any] = ["heroId": hero.heroID, "name": hero.name, "heroClass": hero.classID,
            "portraitId": hero.portraitID, "peerKey": hero.peerKey, "deviceCode": hero.deviceCode]
        return NativeGame.event("nextEntry", ["previous": previous.map(RuleValue.encode) as Any, "view": store.parse(data).view(tournamentID)?.raw as Any,
            "tournamentId": tournamentID, "playerId": myPlayerID, "hero": profile, "teamCode": teamCode as Any, "withdrawn": withdrawn,
            "createsTeam": createsTeam, "rules": rulesVersion, "protocol": StreamHub.protocolVersion, "nowMs": nowMs]).decode()
    }
    public func myEntry(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> Tourney.EntryDoc? {
        store.parse(data).entries.first { $0.tournamentId.string == tournamentID && $0.playerId.string == myPlayerID }?.decode()
    }
    public func typedCode(_ raw: String) -> String { NativeGame.event("typedCode", ["code": raw.uppercased()]).text }
    public func ladder(_ data: TourneyData, tournamentID: String, myPlayerID: String) -> TourneyPhoneLadder? {
        store.parse(data).tournament(tournamentID).flatMap { NativeGame.event("ladder", ["t": $0.raw, "player": myPlayerID]).optional?.decode() }
    }
    public func match(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyPhoneMatch? {
        let p = store.parse(data)
        guard let t = p.tournament(tournamentID), let b = p.bracket(tournamentID), let seats = NativeTournament.seats(b, matchID) else { return nil }
        let winner = NativeGame.event("winnerTeam", ["b": b.raw, "match": matchID]).number?.intValue
        let forfeit = winner != nil && b.matches.list.first(where: { $0.id.string == matchID })?.how.string == "FORFEIT"
        return TourneyPhoneMatch(hostPeerKey: t.hostPeerKey.text, seats: seats, portraits: Dictionary(uniqueKeysWithValues: seats.map { ($0.playerId, $0.portraitId) }),
                                 winnerTeam: winner, forfeit: forfeit)
    }
    public func correctionLine(before: TourneyData?, now: TourneyData, tournamentID: String, myPlayerID: String) -> String? {
        guard let before, before.version != now.version, let b = store.parse(now).bracket(tournamentID) else { return nil }
        return NativeGame.event("correctionLine", ["before": store.parse(before).bracket(tournamentID)?.raw as Any, "b": b.raw,
            "player": myPlayerID, "text": NativeTournament.phoneWords.raw]).string
    }
    public func hostPeerKey(_ data: TourneyData, tournamentID: String) -> String? { store.parse(data).tournament(tournamentID)?.hostPeerKey.string }
    public func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status? {
        store.parse(data).tournament(tournamentID).flatMap { Tourney.Status(rawValue: $0.status.text.lowercased()) }
    }
    public func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String {
        NativeTournament.watchLine(hit, casterName, targetName, cardName, aimedName)
    }
    public func teamName(_ names: [String]) -> String { NativeGame.event("teamName", ["names": names]).text }
    public let phoneText: TourneyPhoneText = {
        let x = NativeTournament.phoneWords
        return TourneyPhoneText(heading: x.heading.text, empty: x.empty.text, register: x.registerTitle.text, withdraw: x.withdrawTitle.text, noHero: x.noHero.text,
                                writeFailed: x.writeFailed.text, createTeam: x.createTeamTitle.text, joinTeam: x.joinTeamTitle.text,
                                playSolo: x.playSoloTitle.text, leaveTeam: x.leaveTeamTitle.text, codeLabel: x.codeLabel.text,
                                codeAccessibility: x.codeAccessibility.text, giveCode: x.giveCode.text, ladder: x.ladder.text, yourPath: x.yourPath.text,
                                allMatches: x.allMatches.text, upNext: x.upNext.text, against: x.against.text, won: x.won.text,
                                youreUp: x.youreUp.text, connecting: x.connecting.text, readyWait: x.readyWait.text, startingIn: x.startingIn.text,
                                youWon: x.youWon.text, youLost: x.youLost.text, replayed: x.replayed.text,
                                watch: x.watch.text, stopWatching: x.stopWatching.text, watchFull: x.watchFull.text, watchWaiting: x.watchWaiting.text,
                                watchingRow: x.watchingRow.text, watchWins: x.watchWins.text, aCard: x.aCard.text,
                                stopWatchingLabel: x.stopWatchingLabel.text,
                                youWonForfeit: x.youWonForfeit.text, youLostForfeit: x.youLostForfeit.text,
                                winsByForfeit: NativeTournament.watchWords.winsByForfeit.text,
                                teamWins: x.teamWins.text, teamWinsByForfeit: NativeTournament.watchWords.teamWinsByForfeit.text,
                                castOn: NativeTournament.teamWords.castOn.text, guardedChip: NativeTournament.teamWords.guarded.text)
    }()
}

public final class SharedTourneyHostRules: TourneyHostRules {
    private let store = NativeTournament()
    public init() {}
    public var rulesVersion: Int { NativeGame.base.version.int }

    private func row(_ r: RuleValue) -> TourneyHostRow {
        TourneyHostRow(id: r.playerId.text, name: r.name.text, classID: r.classId.text, portraitID: r.portraitId.int, bot: r.bot.flag,
            teamLine: r.teamLine.text, overLimit: r.overLimit.flag, className: r.className.text, teamID: r.teamId.text, teamName: r.teamName.text)
    }
    public func board(_ data: TourneyData, tournamentID: String) -> TourneyHostBoard? {
        guard let v = store.parse(data).view(tournamentID) else { return nil }
        let b = NativeGame.event("board", ["view": v.raw, "balance": NativeGame.base.raw])
        return TourneyHostBoard(title: b.title.text, countLine: b.countLine.text, teamsLine: b.teamsLine.string,
            solosLine: b.solosLine.string, steps: b.steps.strings, rows: b.rows.list.map(row), canStart: b.canStart.flag, startLine: b.startLine.string)
    }
    public func hostRows(_ data: TourneyData, tournamentID: String) -> [TourneyHostRow] {
        guard let t = store.parse(data).tournament(tournamentID) else { return [] }
        return NativeGame.event("hostRows", ["t": t.raw, "balance": NativeGame.base.raw]).list.map(row)
    }
    public func ladder(_ data: TourneyData, tournamentID: String) -> TourneyHostLadder? {
        store.parse(data).tournament(tournamentID).flatMap { NativeGame.event("ladder", ["t": $0.raw]).optional?.decode() }
    }
    public func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status? {
        store.parse(data).tournament(tournamentID).flatMap { Tourney.Status(rawValue: $0.status.text.lowercased()) }
    }
    public func tournament(_ data: TourneyData, tournamentID: String) -> Tourney.TournamentDoc? {
        guard let t = store.parse(data).tournament(tournamentID) else { return nil }
        return Tourney.TournamentDoc(tournamentId: t.tournamentId.text, hostPeerKey: t.hostPeerKey.text, hostName: t.hostName.text,
            format: t.format.text == "TWO_V_TWO" ? .twoVTwo : .oneVOne, status: Tourney.Status(rawValue: t.status.text.lowercased())!,
            rules: t.rules.number?.intValue, protocol: t["protocol"].number?.intValue, eventName: t.eventName.text,
            tableLabel: t.tableLabel.text, seed: t.seed.long, createdAtMs: t.createdAtMs.long, updatedAtMs: t.updatedAtMs.long)
    }
    private func match(_ m: RuleValue) -> Tourney.Match {
        Tourney.Match(id: m.id.text, round: m.round.int, index: m.index.int, teamA: m.teamA.string, teamB: m.teamB.string,
            status: Tourney.MatchStatus(rawValue: m.status.text.lowercased())!, winner: m.winner.string,
            how: m.how.string.flatMap { Tourney.MatchEnd(rawValue: $0.lowercased()) }, feedsMatch: m.feedsMatch.string)
    }
    public func freeze(_ data: TourneyData, tournamentID: String) -> Tourney.Start? {
        guard let v = store.parse(data).view(tournamentID),
              let frozen = NativeGame.event("freeze", ["view": v.raw, "balance": NativeGame.base.raw]).optional else { return nil }
        func ordered<T: Decodable>(_ values: RuleValue, _ type: T.Type) -> [T] {
            values.object.sorted { $0.key < $1.key }.map { RuleValue($0.value).decode() }
        }
        return Tourney.Start(entrants: ordered(frozen.entrants, Tourney.Entrant.self),
            teams: frozen.format.text == "TWO_V_TWO" ? ordered(frozen.teams, Tourney.Team.self) : [], matches: frozen.matches.list.map(match))
    }
    private func result(_ change: RuleValue?) -> Tourney.Result? {
        change.map { Tourney.Result(matches: $0.matches.list.map(match), champion: $0.champion.string, reopen: $0.reopen.flag) }
    }
    public func testAdvance(_ data: TourneyData, tournamentID: String, count: Int, botsWin: Bool) -> Tourney.Result? {
        result(store.parse(data).tournament(tournamentID).flatMap {
            NativeGame.event("testAdvance", ["t": $0.raw, "count": count, "botsWin": botsWin]).optional
        })
    }
    private func withBracket(_ data: TourneyData, _ id: String, _ op: String, _ fields: [String: Any] = [:]) -> RuleValue? {
        guard let bracket = store.parse(data).bracket(id) else { return nil }
        var q = fields
        q["b"] = bracket.raw
        return NativeGame.event(op, q).optional
    }
    public func activeMatch(_ data: TourneyData, tournamentID: String) -> TourneyActiveMatch? {
        withBracket(data, tournamentID, "current").map { TourneyActiveMatch(matchId: $0.id.text, live: $0.status.text == "LIVE") }
    }
    public func matchSeats(_ data: TourneyData, tournamentID: String, matchID: String) -> [TourneyMatchSeat]? {
        store.parse(data).bracket(tournamentID).flatMap { NativeTournament.seats($0, matchID) }
    }
    public func stageSeed(_ data: TourneyData, tournamentID: String, matchID: String) -> Int? {
        withBracket(data, tournamentID, "stageSeed", ["match": matchID])?.int
    }
    public func role(_ data: TourneyData, tournamentID: String, playerID: String) -> TourneyMatchRole {
        guard let r = withBracket(data, tournamentID, "role", ["player": playerID]) else { return .none }
        return .fighter(matchId: r.matchId.text, slot: r.slot.int)
    }
    public func canWatch(_ data: TourneyData, tournamentID: String, playerID: String) -> Bool {
        withBracket(data, tournamentID, "canWatch", ["player": playerID])?.flag ?? false
    }
    public func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String {
        NativeTournament.watchLine(hit, casterName, targetName, cardName, aimedName)
    }
    public func teamName(_ names: [String]) -> String { NativeGame.event("teamName", ["names": names]).text }
    public func matchNumber(_ matchID: String) -> Int? { NativeGame.event("matchNumber", ["match": matchID]).number?.intValue }
    public func championsLine(_ data: TourneyData, tournamentID: String) -> String? {
        store.parse(data).tournament(tournamentID).flatMap { NativeGame.event("championsLine", ["t": $0.raw]).string }
    }
    private func change(_ data: TourneyData, _ id: String, _ cmd: String, _ match: String = "", side: Int? = nil, how: String = "PLAYED") -> Tourney.Result? {
        result(withBracket(data, id, "change", ["cmd": cmd, "match": match, "side": side as Any, "how": how]))
    }
    public func call(_ data: TourneyData, tournamentID: String) -> Tourney.Result? { change(data, tournamentID, "next") }
    public func goLive(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? { change(data, tournamentID, "live", matchID) }
    public func replay(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? { change(data, tournamentID, "replay", matchID) }
    public func played(_ data: TourneyData, tournamentID: String, matchID: String, winnerTeam: Int) -> Tourney.Result? {
        change(data, tournamentID, "played", matchID, side: winnerTeam)
    }
    public func relaunch(_ data: TourneyData, tournamentID: String) -> Tourney.Result? { change(data, tournamentID, "resume") }
    public func forfeit(_ data: TourneyData, tournamentID: String, matchID: String, loserTeam: Int) -> Tourney.Result? {
        change(data, tournamentID, "forfeit", matchID, side: loserTeam)
    }
    public func restart(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? { change(data, tournamentID, "restart", matchID) }
    public func correct(_ data: TourneyData, tournamentID: String, matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result? {
        change(data, tournamentID, "correct", matchID, side: team, how: how == .forfeit ? "FORFEIT" : "PLAYED")
    }
    public func bracketMatch(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Match? {
        store.parse(data).bracket(tournamentID)?.matches.list.first { $0.id.string == matchID }.map(match)
    }
    public func correctionSheet(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyCorrectionSheet? {
        withBracket(data, tournamentID, "correctionSheet", ["match": matchID])?.decode()
    }
    public func resumeCard(_ data: TourneyData, tournamentID: String) -> TourneyResumeCard? {
        withBracket(data, tournamentID, "resumeCard", ["text": NativeTournament.hostWords.raw])?.decode()
    }
    public func matchPanel(_ data: TourneyData, tournamentID: String, seats: [TourneySeatState], live: TourneyMatchLive?,
                           lastMatchID: String?, restarted: Bool, saving: TourneySavingState?) -> TourneyHostMatchPanel? {
        var details = live.map { RuleValue.encode($0) as! [String: Any] }
        if live?.teamPerMille.isEmpty == true { details?.removeValue(forKey: "teamPerMille") }
        return withBracket(data, tournamentID, "staffPanel", ["seats": RuleValue.encode(seats), "live": details as Any,
            "lastMatchId": lastMatchID as Any, "restarted": restarted, "saving": saving?.rawValue as Any, "text": NativeTournament.hostWords.raw])?.decode()
    }
    private func launchState(_ value: TournamentHost.LaunchState) -> String {
        switch value {
        case .ready: "READY"
        case .waitingForDocuments: "WAITING_FOR_DOCUMENTS"
        case .cancellingSaved: "CANCELLING_SAVED"
        case .heldRaidTableInUse: "HELD_RAID_TABLE_IN_USE"
        case .heldCancelFailed: "HELD_CANCEL_FAILED"
        case .heldNoSync: "HELD_NO_SYNC"
        }
    }
    public func launchLine(_ state: TournamentHost.LaunchState) -> String? { NativeGame.event("hostLaunchLine", ["launch": launchState(state)]).string }
    public func modeLockLine(registrationOpen: Bool, raidTableInUse: Bool, inRaid: Bool, launch: TournamentHost.LaunchState,
                             tournamentRunning: Bool) -> String? {
        NativeGame.event("modeLockLine", ["launch": launchState(launch), "registrationOpen": registrationOpen, "raidTableInUse": raidTableInUse,
            "inRaid": inRaid, "tournamentRunning": tournamentRunning]).string
    }
    public func openLockLine(raidTableInUse: Bool, syncRunning: Bool) -> String? {
        NativeGame.event("openLockLine", ["raidTableInUse": raidTableInUse, "syncRunning": syncRunning]).string
    }
    public func removeTitle(_ name: String) -> String { NativeGame.event("removeTitle", ["name": name]).text }
    public func newTeamCodes(_ data: TourneyData, tournamentID: String, count: Int, seed: Int64) -> [String] {
        NativeTournament.codes(store.parse(data), tournamentID, seed, count)
    }
    public let hostText: TourneyHostText = {
        let x = NativeTournament.hostWords
        return TourneyHostText(
            modeRaid: x.modeRaid.text, modeTournament: x.modeTournament.text, format: x.format.text, oneVOne: x.oneVOne.text, twoVTwo: x.twoVTwo.text,
            open: x.open.text, opening: x.opening.text, entrants: x.entrants.text, bot: x.bot.text,
            remove: x.remove.text, removeMessage: x.removeMessage.text, removeConfirm: x.removeConfirm.text, removeKeep: x.removeKeep.text,
            cancel: x.cancel.text, cancelTitle: x.cancelTitle.text, cancelMessage: x.cancelMessage.text, cancelConfirm: x.cancelConfirm.text,
            cancelKeep: x.cancelKeep.text, cancelling: x.cancelling.text, cancelFailed: x.cancelFailed.text,
            idleTitle: x.idleTitle.text, idleLine: x.idleLine.text, raidPaused: x.raidPaused.text,
            openFailed: x.openFailed.text, openNoSync: x.openNoSync.text, raidStarting: x.raidStarting.text,
            start: x.start.text, startTitle: x.startTitle.text, startMessage: x.startMessage.text, startConfirm: x.startConfirm.text,
            startKeep: x.startKeep.text, starting: x.starting.text, startFailed: x.startFailed.text, startLocked: x.startLocked.text,
            notFullAnyMore: x.notFullAnyMore.text, ladder: x.ladder.text, champion: x.champion.text, championTbd: x.championTbd.text,
            cancelRunningMessage: x.cancelRunningMessage.text, newTournament: x.newTournament.text,
            nextMatch: x.nextMatch.text, startMatch: x.startMatch.text,
            startingIn: x.startingIn.text, boothWins: x.boothWins.text, replayLine: x.replayLine.text,
            forfeitConfirm: x.forfeitConfirm.text, forfeitKeep: x.forfeitKeep.text,
            restart: x.restart.text, restartTitle: x.restartTitle.text, restartMessage: x.restartMessage.text,
            restartConfirm: x.restartConfirm.text, restartKeep: x.restartKeep.text,
            saving: x.saving.text, stillSaving: x.stillSaving.text, winsByForfeit: x.winsByForfeit.text,
            changeResult: x.changeResult.text, changeConfirm: x.changeConfirm.text, changeKeep: x.changeKeep.text,
            resumeTitle: x.resumeTitle.text, resume: x.resume.text, resuming: x.resuming.text,
            won: NativeTournament.phoneWords.won.text, against: NativeTournament.phoneWords.against.text,
            teamWins: x.teamWins.text, teamWinsByForfeit: x.teamWinsByForfeit.text,
            pingNotLinked: x.pingNotLinked.text, pingBluetooth: x.pingBluetooth.text, pingBusy: x.pingBusy.text, pingBot: x.pingBot.text,
            pingLegend: x.pingLegend.text, watchingStrip: x.watchingStrip.text, waitingForPartner: x.waitingForPartner.text,
            championsTitle: x.championsTitle.text, championsLine: x.championsLine.text, matchTitle: x.matchTitle.text,
            bracketWin: x.bracketWin.text, championTitle: x.championTitle.text)
    }()
}
