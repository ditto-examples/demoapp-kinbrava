import SwiftUI

// The host's PvP Tournament screens (phase 2: registration). Every word comes from the shared `Registration` through
// `TournamentHost` (`text`, `board`, `launchLine`, `modeLockLine`, `removeTitle`); nothing here decides a rule.
// - `HostModeSwitch`: RAID | PVP TOURNAMENT under the brand row of the main view.
// - `HostTournamentControls`: the main view in PVP TOURNAMENT mode (format, OPEN REGISTRATION, the entrants with
//   REMOVE, CANCEL TOURNAMENT).
// - `HostTournamentBoardView`: the detail view in PVP TOURNAMENT mode, the booth's display.
// Icons (`mode_*`, `tourney_*`) come in a later task; until then the choice buttons show their title alone, centred.

/// RAID | PVP TOURNAMENT: the current one gold, both locked with the reason while the mode can't change (muted for
/// an ordinary reason, warn orange for an unresolved saved registration).
struct HostModeSwitch: View {
    let tournament: TournamentHost

    var body: some View {
        let x = tournament.text
        let free = tournament.canSwitchMode
        VStack(alignment: .leading, spacing: 6) {
            TourneyChoicePair(
                left: .init(title: x.modeRaid, icon: "mode_raid", selected: tournament.mode == .raid, enabled: free) {
                    tournament.mode = .raid
                },
                right: .init(title: x.modeTournament, icon: "mode_tournament", selected: tournament.mode == .tournament,
                             enabled: free) {
                    tournament.mode = .tournament
                })
            if let why = tournament.modeLockLine {
                Text(why).font(.px(.caption, .bold))
                    .foregroundStyle(tournament.launchLine != nil ? Palette.warn : Palette.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// Two choices side by side (the mode switch, the format picker), their titles at one size: the largest (up to 15 pt,
/// scaled with Dynamic Type) at which both fit their half of the row, so "PVP TOURNAMENT" and "RAID" always match.
struct TourneyChoicePair: View {
    struct Choice {
        let title: String
        let icon: String
        let selected: Bool
        let enabled: Bool
        let action: () -> Void
    }

    let left: Choice
    let right: Choice
    @State private var width: CGFloat = 0
    /// 15 pt at the default text size, scaling with Dynamic Type (as `PlayingCard.nameSize`).
    @ScaledMetric(relativeTo: .body) private var preferred: CGFloat = 15

    static let spacing: CGFloat = 10, padding: CGFloat = 14, icon: CGFloat = 26, iconGap: CGFloat = 8

    var body: some View {
        let size = titleSize
        HStack(spacing: Self.spacing) {
            TourneyChoiceButton(choice: left, titleSize: size)
            TourneyChoiceButton(choice: right, titleSize: size)
        }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
    }

    /// The shared title size for the measured row width (`preferred` until it is known).
    private var titleSize: CGFloat {
        let half = (width - Self.spacing) / 2 - 2 * Self.padding
        return [left, right].map { c in
            let room = half - (UIArt.icon(c.icon) != nil ? Self.icon + Self.iconGap : 0)
            return CardRulesText.fittingSize(c.title, preferred: preferred, width: room, weight: .bold, wholeLine: true)
        }.min() ?? preferred
    }
}

/// One choice: the pixel button frame, its icon (no slot while the art is missing, so the title stays centred), gold
/// and outlined when selected, muted otherwise. Locked: the selected one keeps its look, the other dims.
struct TourneyChoiceButton: View {
    let choice: TourneyChoicePair.Choice
    let titleSize: CGFloat

    var body: some View {
        let on = choice.selected
        Button(action: choice.action) {
            HStack(spacing: TourneyChoicePair.iconGap) {
                if let art = UIArt.icon(choice.icon) {
                    Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                        .frame(width: TourneyChoicePair.icon, height: TourneyChoicePair.icon)
                        .saturation(on ? 1 : 0)
                }
                Text(choice.title).font(.custom(PixelFont.name(.bold), fixedSize: titleSize)).lineLimit(1)
                    .foregroundStyle(on ? Palette.gold : Palette.muted)
            }
            .padding(.horizontal, TourneyChoicePair.padding).padding(.vertical, 11)
            .frame(maxWidth: .infinity)
            .background { FramePanel("button_frame", pixelScale: 0.35).opacity(on ? 1 : 0.6) }
            .overlay { if on { RoundedRectangle(cornerRadius: 6).stroke(Palette.gold, lineWidth: 2) } }
            .opacity(choice.enabled || on ? 1 : 0.5)
            .contentShape(Rectangle())
        }
        // Its own style: SwiftUI's plain style greys a disabled label, which would dim the current choice too.
        .buttonStyle(ChoicePress())
        .disabled(!choice.enabled)
        .accessibilityAddTraits(on ? [.isButton, .isSelected] : .isButton)
    }
}

private struct ChoicePress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.97 : 1)
            .animation(.easeOut(duration: 0.08), value: configuration.isPressed)
    }
}

/// The main view in PVP TOURNAMENT mode: before OPEN, the format and OPEN REGISTRATION; during the registration, the
/// board's lines, the entrants (REMOVE asks first) and CANCEL TOURNAMENT (asks first).
struct HostTournamentControls: View {
    let tournament: TournamentHost
    @State private var confirmCancel = false
    @State private var confirmStart = false
    /// Phase 6: the FORFEIT being asked about, RESTART MATCH's question (each with the match and seats it was asked about,
    /// Task 6 ruling f), the match whose CHANGE RESULT sheet is open.
    @State private var forfeitAsk: TourneyForfeitQuestion?
    @State private var restartAsk: TourneyRestartQuestion?
    @State private var correcting: CorrectionTarget?

    var body: some View {
        let x = tournament.text
        VStack(alignment: .leading, spacing: 10) {
            if tournament.tournamentID == nil {
                setup(x)
            } else if tournament.stage == .done {
                done(x)
            } else if tournament.stage == .resumeOffered {
                // Phase 6: keyed on the stage, not on the card, so RESUME and CANCEL show even when the bracket can't be
                // read whole (no card lines then, only the title).
                resumeCard(x)
            } else if let board = tournament.board {
                if tournament.stage == .running { running(board, x) } else { registration(board, x) }
            } else {
                // The host's own document hasn't arrived (or its observer failed): CANCEL stays reachable, so this is
                // never a dead end until a relaunch.
                Text(x.opening).font(.px(.callout)).foregroundStyle(Palette.muted)
                cancelControls(x)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .sheet(item: $correcting) { target in
            HostCorrectionSheet(tournament: tournament, matchID: target.id)
        }
        // Task 6 fix round 1: the panel went (the match ended, CANCEL, the final, another stage): its questions go with it,
        // so a stale alert can't flash up when the next panel appears.
        .onChange(of: tournament.stage == .running && tournament.matches?.panel != nil) { _, shown in
            if !shown { forfeitAsk = nil; restartAsk = nil }
        }
    }

    private func setup(_ x: TourneyHostText) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(x.format).font(.px(.caption)).foregroundStyle(Palette.muted)
            TourneyChoicePair(
                left: .init(title: x.oneVOne, icon: "tourney_1v1", selected: tournament.format == .oneVOne, enabled: true) {
                    tournament.format = .oneVOne
                },
                right: .init(title: x.twoVTwo, icon: "tourney_2v2", selected: tournament.format == .twoVTwo, enabled: true) {
                    tournament.format = .twoVTwo
                })
            PixelButton(x.open, icon: nil) { tournament.openRegistration() }
                .disabled(!tournament.canOpen)
            // The Raid table is in use (a phone seated before PVP TOURNAMENT): the mode switch's line; or Ditto isn't
            // running yet. Both from the shared rule.
            if let why = tournament.openLockLine {
                Text(why).font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            // OPEN's write failed: nothing is open (fix5 N4), so the operator is told, not shown the setup in silence.
            if tournament.openFailedShown {
                Text(x.openFailed).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func registration(_ board: TourneyHostBoard, _ x: TourneyHostText) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(board.title).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                .fixedSize(horizontal: false, vertical: true)
            Text(board.countLine).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
            if let teams = board.teamsLine, !teams.isEmpty {
                Text(teams).font(.px(.caption)).foregroundStyle(Palette.text)
            }
            if let solos = board.solosLine {
                Text(solos).font(.px(.caption)).foregroundStyle(Palette.muted)
            }
            startControls(board, x)
            if !board.rows.isEmpty {
                Text(x.entrants).font(.px(.caption)).foregroundStyle(Palette.muted).padding(.top, 4)
                ForEach(board.rows) { row in
                    TourneyEntrantRow(row: row, x: x, removeTitle: tournament.removeTitle(row.name)) {
                        tournament.remove(playerID: row.id)
                    }
                    // No REMOVE while the CANCEL or START is being written (`remove` would ignore it in silence).
                    .disabled(tournament.cancelState == .writing || tournament.startState == .writing)
                }
            }
            cancelControls(x)
        }
    }

    /// START TOURNAMENT under the count: the one obvious next button, greyed with the locked line until the bracket is
    /// full; asks first (it closes registration for good), then the lines for its write.
    @ViewBuilder
    private func startControls(_ board: TourneyHostBoard, _ x: TourneyHostText) -> some View {
        let state = tournament.startState
        TourneyIconButton(x.start, icon: "tourney_start") { confirmStart = true }
            .disabled(!board.canStart || state == .writing || tournament.cancelState == .writing)
            .confirmationDialog(x.startTitle, isPresented: $confirmStart, titleVisibility: .visible) {
                Button(x.startConfirm) { tournament.start() }
                Button(x.startKeep, role: .cancel) {}
            } message: {
                Text([board.startLine, x.startMessage].compactMap { $0 }.joined(separator: "\n"))
            }
        if let line = board.startLine {
            Text(line).font(.px(.caption, .bold)).foregroundStyle(board.canStart ? Palette.gold : Palette.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
        switch state {
        case .writing: Text(x.starting).font(.px(.caption)).foregroundStyle(Palette.muted)
        case .failed: Text(x.startFailed).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
        case .notFull: Text(x.notFullAnyMore).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
        case .idle: EmptyView()
        }
    }

    /// Running: the ladder's headline and the next match, the match panel, the entrants of the frozen bracket (no
    /// REMOVE; shared `Ladder.hostRows`, so a late entry, a withdrawal or a hero change after START never shows here) and
    /// CANCEL TOURNAMENT with its running message.
    private func running(_ board: TourneyHostBoard, _ x: TourneyHostText) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tournament.ladder?.title ?? board.title).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                .fixedSize(horizontal: false, vertical: true)
            if let next = tournament.ladder?.nextLine {
                Text(next).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            matchPanel(x)
            // The frozen bracket only (never the live entries; the waiting list is not in it).
            let rows = tournament.frozenRows
            if !rows.isEmpty {
                Text(x.entrants).font(.px(.caption)).foregroundStyle(Palette.muted).padding(.top, 4)
                ForEach(rows) { row in
                    TourneyEntrantRow(row: row, x: x, onRemove: nil)
                }
            }
            cancelControls(x, message: x.cancelRunningMessage)
        }
    }

    /// The match panel (phase 4, every word from the shared `Match.host`): "NOW: a against b", a line per seat, NEXT MATCH
    /// or START MATCH (greyed while a person is not here yet; the seat lines say who), and the status line (countdown,
    /// live line, "{name} wins", the replay line). 2v2 (phase 7): four seat lines, team names, the team words.
    /// Phase 6: FORFEIT {name} per side (phase 7: "FORFEIT Vex & Mara" per team in 2v2) (warn-tinted and outlined once that seat's no-show clock ran out), RESTART MATCH,
    /// CHANGE RESULT (the correction sheet), each asking first; while a staff change saves (`locked`) every match button is
    /// greyed and the status line says so. CANCEL TOURNAMENT (below the panel) stays live.
    @ViewBuilder
    private func matchPanel(_ x: TourneyHostText) -> some View {
        if tournament.matches?.panel != nil {
            // Phase 6: the no-show clock counts on the host's clock, which no observed state follows: the panel is redrawn
            // twice a second, so "not here yet · 0:42" counts down and FORFEIT lights up at 0 with no other change. The
            // questions hang outside the timeline, so a redraw never closes one.
            TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                if let p = tournament.matches?.panel { panelBody(p, x) }
            }
            // Task 6 (ruling g): alerts, not confirmation dialogs, so KEEP WAITING / KEEP PLAYING shows on the iPad too
            // (an iPad confirmation dialog is a popover with no cancel button).
            .alert(forfeitAsk?.offer.title ?? "", isPresented: forfeitAsking, presenting: forfeitAsk) { q in
                Button(x.forfeitConfirm, role: .destructive) { tournament.forfeit(team: q.offer.team, expected: q.target) }
                Button(x.forfeitKeep, role: .cancel) {}
            } message: { q in
                Text(q.offer.message)
            }
            .alert(x.restartTitle, isPresented: restartAsking, presenting: restartAsk) { q in
                Button(x.restartConfirm, role: .destructive) { tournament.restartMatch(expected: q.target) }
                Button(x.restartKeep, role: .cancel) {}
            } message: { _ in
                Text(x.restartMessage)
            }
            // Task 6 (ruling f): a question whose offer went away (the match changed while it was open) closes itself.
            // The panel's clock lines change with no observed state, so this looks twice a second while one is open.
            .task(id: forfeitAsk != nil || restartAsk != nil) {
                while !Task.isCancelled, forfeitAsk != nil || restartAsk != nil {
                    closeStaleQuestions()
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        }
    }

    /// Closes the FORFEIT or RESTART question once the panel no longer offers it for the match and seats it was asked
    /// about (the engine refuses a stale confirmation too, logged).
    private func closeStaleQuestions() {
        let p = tournament.matches?.panel
        let target = tournament.staffTarget
        if let q = forfeitAsk, !q.stillOffered(in: p, target: target) { forfeitAsk = nil }
        if let q = restartAsk, !q.stillOffered(in: p, target: target) { restartAsk = nil }
    }

    private func panelBody(_ p: TourneyHostMatchPanel, _ x: TourneyHostText) -> some View {
        let locked = p.locked || tournament.staffLocked
        // Task 6 (plan 2026-12-04): the booth's framed card; the buttons, their places and actions are unchanged.
        return BoothCard(scale: 0.85, padding: 14) { panelLines(p, x, locked: locked) }
    }

    private func panelLines(_ p: TourneyHostMatchPanel, _ x: TourneyHostText, locked: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if let title = p.title {
                Text(title).font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                    .fixedSize(horizontal: false, vertical: true)
            }
            ForEach(Array(p.seatLines.enumerated()), id: \.offset) { _, line in
                Text(line).font(.px(.caption)).foregroundStyle(Palette.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            switch p.button {
            case .nextMatch:
                PixelButton(x.nextMatch, compact: true) { tournament.nextMatch() }
                    .disabled(locked)
            case .startMatch:
                PixelButton(x.startMatch, compact: true) { tournament.startMatch() }
                    .disabled(locked)
            case .startMatchWaiting:
                PixelButton(x.startMatch, compact: true) {}.disabled(true)
            case nil:
                EmptyView()
            }
            if let status = p.statusLine {
                Text(status).font(.px(.caption, .bold))
                    .foregroundStyle(p.locked ? Palette.warn : p.button == nil && p.title == nil ? Palette.muted : Palette.gold)
                    .fixedSize(horizontal: false, vertical: true)
            }
            staffButtons(p, x, locked: locked)
        }
    }

    /// Phase 6: the staff buttons under the panel's status line, in a wrapping row. Each asks first.
    @ViewBuilder
    private func staffButtons(_ p: TourneyHostMatchPanel, _ x: TourneyHostText, locked: Bool) -> some View {
        if !p.forfeit.isEmpty || p.restart || p.changeResult != nil {
            FlowRow(spacing: 8) {
                ForEach(p.forfeit, id: \.team) { offer in
                    ForfeitButton(offer: offer) { forfeitAsk = TourneyForfeitQuestion(offer: offer, target: tournament.staffTarget) }
                        .disabled(locked)
                }
                if p.restart {
                    PixelButton(x.restart, compact: true, tint: Palette.text) {
                        restartAsk = TourneyRestartQuestion(target: tournament.staffTarget)
                    }
                    .disabled(locked)
                }
                if let id = p.changeResult {
                    PixelButton(x.changeResult, compact: true, tint: Palette.text) { correcting = CorrectionTarget(id: id) }
                        .disabled(locked)
                }
            }
            .padding(.top, 2)
        }
    }

    private var forfeitAsking: Binding<Bool> {
        Binding(get: { forfeitAsk != nil }, set: { if !$0 { forfeitAsk = nil } })
    }

    private var restartAsking: Binding<Bool> {
        Binding(get: { restartAsk != nil }, set: { if !$0 { restartAsk = nil } })
    }

    /// Phase 6: a tournament found running at relaunch. "A TOURNAMENT IS RUNNING", its format, size and round, the next or
    /// interrupted match (shared `Ladder.resumeCard`; only the title when the bracket can't be read whole), RESUME (greyed
    /// with "Resuming…" while its write lands) and CANCEL TOURNAMENT. Nothing is written and no match is served until RESUME.
    private func resumeCard(_ x: TourneyHostText) -> some View {
        let card = tournament.resumeCard
        let resuming = tournament.resuming
        return VStack(alignment: .leading, spacing: 8) {
            Text(card?.title ?? x.resumeTitle).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            if let card {
                Text(card.line).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                    .fixedSize(horizontal: false, vertical: true)
                if let next = card.next {
                    Text(next).font(.px(.callout)).foregroundStyle(Palette.text)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            TourneyIconButton(x.resume, icon: "tourney_start") { tournament.resume() }
                .disabled(resuming || tournament.cancelState == .writing)
            if resuming {
                Text(x.resuming).font(.px(.caption)).foregroundStyle(Palette.muted)
            }
            cancelControls(x, message: x.cancelRunningMessage)
        }
    }

    /// Done: the trophy, CHAMPION, the winner's name and NEW TOURNAMENT (back to the format picker; until it is pressed
    /// OPEN REGISTRATION would answer "already open"). Phase 6: the final stays correctable until NEW TOURNAMENT, from the
    /// booth's bracket and (Task 6, ruling d) from CHANGE RESULT next to NEW TOURNAMENT (the same sheet); while that change
    /// saves (or a PLAY AGAIN of the final has landed but is not read back yet) both are greyed, with the saving line.
    private func done(_ x: TourneyHostText) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                if let art = UIArt.icon("tourney_champion") {
                    Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                        .frame(width: 44, height: 44)
                }
                VStack(alignment: .leading, spacing: 2) {
                    if let name = tournament.ladder?.championName {
                        Text(x.champion).font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                        Text(name).font(.px(size: 20, .heavy))
                            .foregroundStyle(Palette.gold).fixedSize(horizontal: false, vertical: true)
                    } else if let title = tournament.board?.title {
                        // No readable ladder: the shared "… OVER" title, not "to be decided".
                        Text(title).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            if let saving = tournament.matches?.saving {
                Text(saving == .stillSaving ? x.stillSaving : x.saving).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                    .fixedSize(horizontal: false, vertical: true)
            }
            TourneyIconButton(x.newTournament, icon: nil) { tournament.newTournament() }
                .disabled(!tournament.canStartNew)
            if let finalID = tournament.ladder?.rounds.last?.matches.last?.id, tournament.correctionSheet(matchID: finalID) != nil {
                PixelButton(x.changeResult, compact: true, tint: Palette.text) { correcting = CorrectionTarget(id: finalID) }
                    .disabled(tournament.staffLocked)
            }
        }
    }

    /// CANCEL TOURNAMENT (asks first) and the line for its write in flight or failed.
    @ViewBuilder
    private func cancelControls(_ x: TourneyHostText, message: String? = nil) -> some View {
        PixelButton(x.cancel, compact: true, tint: Palette.warn) { confirmCancel = true }
            .disabled(tournament.cancelState == .writing)
            .confirmationDialog(x.cancelTitle, isPresented: $confirmCancel, titleVisibility: .visible) {
                Button(x.cancelConfirm, role: .destructive) { tournament.cancel() }
                Button(x.cancelKeep, role: .cancel) {}
            } message: {
                Text(message ?? x.cancelMessage)
            }
            .padding(.top, 4)
        switch tournament.cancelState {
        case .writing: Text(x.cancelling).font(.px(.caption)).foregroundStyle(Palette.muted)
        case .failed: Text(x.cancelFailed).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
        case .idle: EmptyView()
        }
    }
}

/// The match a CHANGE RESULT sheet is open for (`sheet(item:)`).
struct CorrectionTarget: Identifiable, Equatable {
    let id: String
}


/// Phase 6: FORFEIT {name} (the shared offer's label). Highlighted once that seat's no-show clock ran out: warn tint and
/// a warn outline (Decision 1); otherwise plain. VoiceOver reads the label ("FORFEIT Mara").
struct ForfeitButton: View {
    let offer: TourneyForfeitOffer
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        PixelButton(offer.label, compact: true, tint: offer.highlighted ? Palette.warn : Palette.text, action: action)
            .overlay {
                if offer.highlighted && isEnabled {
                    RoundedRectangle(cornerRadius: 6).stroke(Palette.warn, lineWidth: 2)
                }
            }
    }
}

/// Phase 6, plan Decision 4: the CHANGE RESULT sheet of one match (shared `Match.correctionSheet`): "Change Vex against
/// Mara", then "Vex WINS", "Mara WINS", PLAY AGAIN; the current winner's option greyed with a check mark and never
/// tappable. A choice asks first (its own question and message), then CHANGE writes it and closes the sheet; KEEP RESULT
/// closes it. The panel's CHANGE RESULT and a tap on a correctable bracket match both open it. It closes by itself once
/// the match can't be corrected any more (its fed match started, NEW TOURNAMENT, CANCEL).
struct HostCorrectionSheet: View {
    let tournament: TournamentHost
    let matchID: String
    @State private var asking: TourneyCorrectionOption?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let x = tournament.text
        let sheet = tournament.correctionSheet(matchID: matchID)
        VStack(alignment: .leading, spacing: 12) {
            if let sheet {
                Text(sheet.title).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                ForEach(Array(sheet.options.enumerated()), id: \.offset) { _, option in
                    CorrectionOptionButton(option: option) { if !option.current { asking = option } }
                        .disabled(option.current || tournament.staffLocked)
                }
            }
            PixelButton(x.changeKeep, compact: true, tint: Palette.text) { dismiss() }
                .padding(.top, 4)
        }
        .padding(20)
        .frame(minWidth: 300, maxWidth: 520, alignment: .leading)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .padding(.top, 12)
        .background(Palette.background.ignoresSafeArea())
        .presentationBackground(Palette.background)
        .presentationDetents([.medium, .large])
        // Task 6 (ruling g): an alert, so KEEP RESULT shows on the iPad too.
        .alert(asking?.confirmTitle ?? "", isPresented: askingBinding, presenting: asking) { option in
            Button(x.changeConfirm, role: .destructive) {
                tournament.correctResult(matchID: matchID, team: option.team)
                dismiss()
            }
            Button(x.changeKeep, role: .cancel) {}
        } message: { option in
            Text(option.confirmMessage)
        }
        .onChange(of: sheet == nil, initial: true) { _, gone in if gone { asking = nil; dismiss() } }
        // Task 6 (ruling f): the question closes once its option is no longer offered as it was (another change landed,
        // so it is now the current winner, or the sheet changed); the engine refuses a stale one too (the rule's nil).
        .onChange(of: sheet) { _, now in
            if let q = asking, !(now?.options.contains { $0 == q && !$0.current } ?? false) { asking = nil }
        }
    }

    private var askingBinding: Binding<Bool> {
        Binding(get: { asking != nil }, set: { if !$0 { asking = nil } })
    }
}

/// One option of the CHANGE RESULT sheet; the current winner's is greyed (by `.disabled`), marked with a check and
/// spoken as selected.
private struct CorrectionOptionButton: View {
    let option: TourneyCorrectionOption
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if option.current {
                    Image(systemName: "checkmark").font(.px(size: 16, .bold)).accessibilityHidden(true)
                }
                Text(option.label).font(.px(size: 18, .bold)).lineLimit(1).minimumScaleFactor(0.6)
            }
            .foregroundStyle(isEnabled ? Palette.gold : Palette.muted)
            .padding(.horizontal, 18).padding(.vertical, 14)
            .frame(maxWidth: .infinity)
            .background { FramePanel("button_frame", pixelScale: 0.4) }
            .opacity(isEnabled ? 1 : 0.55)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(option.current ? [.isButton, .isSelected] : .isButton)
    }
}

/// Buttons in a row that wraps onto the next line when the column is too narrow (the sidebar's staff buttons).
struct FlowRow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews: subviews)
        let width = rows.map(\.width).max() ?? 0
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(0, rows.count - 1))
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for i in row.items {
                let size = subviews[i].sizeThatFits(.unspecified)
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row { var items: [Int] = []; var width: CGFloat = 0; var height: CGFloat = 0 }

    private func arrange(width: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var row = Row()
        for i in subviews.indices {
            let size = subviews[i].sizeThatFits(.unspecified)
            let needed = row.items.isEmpty ? size.width : row.width + spacing + size.width
            if !row.items.isEmpty, needed > width {
                rows.append(row)
                row = Row()
            }
            row.width = row.items.isEmpty ? size.width : row.width + spacing + size.width
            row.height = max(row.height, size.height)
            row.items.append(i)
        }
        if !row.items.isEmpty { rows.append(row) }
        return rows
    }
}

/// One entrant: portrait, hero name (BOT tag for a test bot), class, the team line; an over-limit row is muted.
/// REMOVE asks first (the removal can't be undone).
struct TourneyEntrantRow: View {
    let row: TourneyHostRow
    let x: TourneyHostText
    var removeTitle = ""
    /// nil: no REMOVE button (the bracket is frozen).
    let onRemove: (() -> Void)?
    @State private var confirm = false
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        HStack(spacing: 8) {
            PortraitBadge(id: row.portraitID, size: 30)
            VStack(alignment: .leading, spacing: 1) {
                HStack(spacing: 4) {
                    Text(row.name).font(.px(.callout, .bold)).foregroundStyle(row.overLimit ? Palette.muted : Palette.text)
                        .lineLimit(1)
                    if row.bot { BotTag(title: x.bot) }
                }
                Text(row.teamLine.isEmpty ? row.className : "\(row.className) · \(row.teamLine)")
                    .font(.px(.caption2)).foregroundStyle(row.overLimit ? Palette.warn : Palette.muted)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 4)
            if let onRemove { removeButton(onRemove) }
        }
        .padding(8)
        .background(Color.black.opacity(0.25), in: RoundedRectangle(cornerRadius: 8))
        .opacity(row.overLimit ? 0.7 : 1)
    }

    private func removeButton(_ onRemove: @escaping () -> Void) -> some View {
        Group {
            Button { confirm = true } label: {
                Text(x.remove).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                    .padding(.horizontal, 8).padding(.vertical, 6)
                    .overlay(RoundedRectangle(cornerRadius: 6).stroke(Palette.warn.opacity(0.6)))
                    .opacity(isEnabled ? 1 : 0.4)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("\(x.remove) \(row.name)")
            .confirmationDialog(removeTitle, isPresented: $confirm, titleVisibility: .visible) {
                Button(x.removeConfirm, role: .destructive, action: onRemove)
                Button(x.removeKeep, role: .cancel) {}
            } message: {
                Text(x.removeMessage)
            }
        }
    }
}

/// A button in the pixel frame with an optional art icon (`art/icons`), as OPEN REGISTRATION but with the icon.
struct TourneyIconButton: View {
    let title: String
    let icon: String?
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    init(_ title: String, icon: String?, action: @escaping () -> Void) {
        self.title = title; self.icon = icon; self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if let icon, let art = UIArt.icon(icon) {
                    Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                        .frame(width: 28, height: 28).saturation(isEnabled ? 1 : 0)
                }
                Text(title).font(.px(size: 19, .bold)).lineLimit(1).minimumScaleFactor(0.7)
            }
            .foregroundStyle(isEnabled ? Palette.gold : Palette.muted)
            .padding(.horizontal, 20).padding(.vertical, 16)
            .frame(maxWidth: .infinity)
            .background { FramePanel("button_frame", pixelScale: 0.45) }
            .opacity(isEnabled ? 1 : 0.55)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// The detail view in PVP TOURNAMENT mode, the booth's display. Registration: layout B (`BoothRegistrationView`, plan
/// 2026-12-04 Task 6): the title, how to join in three numbered steps with the count, a tile per team or person with
/// their ping, over the pixel-art hall. Before OPEN: "PVP TOURNAMENT" and the one thing to do. The raid scene is not
/// shown, and keeps its state. Phase 5: while a match counts down, plays or shows its result (`TournamentHost.booth`),
/// the match big (`HostDuelView`, the booth's height) in place of the bracket.
struct HostTournamentBoardView: View {
    let tournament: TournamentHost
    /// Phase 6: the match whose CHANGE RESULT sheet a bracket tap opened.
    @State private var correcting: CorrectionTarget?

    var body: some View {
        Group {
            if let board = registrationBoard {
                BoothRegistrationView(board: board, text: tournament.text, ping: tournament.matches?.ping)
            } else if let ladder = doneLadder {
                // Task 7: the champion screen is the done view (in place of the final's result), until NEW TOURNAMENT,
                // CANCEL or RAID; CHANGE RESULT of the final stays on it.
                champion(ladder, tournament.text)
            } else if tournament.booth == nil, let ladder = runningLadder {
                // Task 7: between matches and while one is only called, the bracket fills the booth.
                bracket(ladder, tournament.text, lines: panelLines)
            } else {
                GeometryReader { geo in
                    // Designed for a 700-point-wide, 620-point-tall column; bigger on a big iPad or Mac window, never
                    // smaller than 0.8. The height bounds it too: the iPad's full-width detail (no sidebar at launch)
                    // would otherwise scale the title up so far that the bracket starts below the screen.
                    let s = BoothStyle.scale(geo.size)
                    ScrollView {
                        content(scale: s, height: geo.size.height - 2 * Self.padV * s, width: geo.size.width - 2 * Self.padH * s)
                            .padding(.horizontal, Self.padH * s).padding(.vertical, Self.padV * s)
                            .frame(maxWidth: .infinity, minHeight: geo.size.height, alignment: .top)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                }
            }
        }
        .background(Palette.background.ignoresSafeArea())
        .sheet(item: $correcting) { target in
            HostCorrectionSheet(tournament: tournament, matchID: target.id)
        }
    }

    /// Phase 6 (Decision 4): every correctable match of the shown bracket is tappable (greyed out of reach while a staff
    /// change saves or CANCEL is being written).
    private func bracket(_ ladder: TourneyHostLadder, _ x: TourneyHostText, lines: [String] = []) -> some View {
        let locked = tournament.staffLocked
        return HostBracketView(ladder: ladder, rows: tournament.frozenRows, text: x, lines: lines,
                               correctable: { !locked && tournament.correctionSheet(matchID: $0) != nil },
                               onCorrect: { correcting = CorrectionTarget(id: $0) })
    }

    /// Task 7: the champion screen, its winners traced through the frozen bracket, with CHANGE RESULT of the final while
    /// it can be changed (the same sheet as the sidebar's) and the saving line while a staff change lands.
    private func champion(_ ladder: TourneyHostLadder, _ x: TourneyHostText) -> some View {
        let finalID = ladder.rounds.last?.matches.last?.id
        let canChange = finalID.map { tournament.correctionSheet(matchID: $0) != nil } ?? false
        let saving = tournament.matches?.saving.map { $0 == .stillSaving ? x.stillSaving : x.saving }
        return BoothChampionView(
            champions: BracketPeople(rows: tournament.frozenRows).champions(ladder) ?? [],
            championName: ladder.championName, line: tournament.championsLine, text: x,
            twoVTwo: tournament.format == .twoVTwo,
            onChangeResult: canChange ? { if let finalID { correcting = CorrectionTarget(id: finalID) } } : nil,
            locked: tournament.staffLocked, saving: saving)
    }

    /// The finished tournament's ladder (its champion known), shown as the champion screen.
    private var doneLadder: TourneyHostLadder? {
        guard tournament.tournamentID != nil, tournament.stage == .done, let ladder = tournament.ladder,
              ladder.championName != nil else { return nil }
        return ladder
    }

    /// The running tournament's ladder (also under the RESUME card).
    private var runningLadder: TourneyHostLadder? {
        guard tournament.tournamentID != nil, tournament.stage == .running || tournament.stage == .resumeOffered else { return nil }
        return tournament.ladder
    }

    /// The match panel's title and status line (the match called, the one just played), under the next line.
    private var panelLines: [String] {
        guard let p = tournament.matches?.panel else { return [] }
        return [p.title, p.statusLine].compactMap { $0 }
    }

    static let padH: CGFloat = 24, padV: CGFloat = 18

    /// The open registration's board while no match is shown (layout B).
    private var registrationBoard: TourneyHostBoard? {
        guard tournament.booth == nil, tournament.tournamentID != nil, tournament.stage == .registration else { return nil }
        return tournament.board
    }

    /// The phones watching the shown match, as rows of the frozen bracket (hero name, portrait); a player the bracket
    /// doesn't list is left out.
    private var watcherRows: [TourneyHostRow] {
        guard let ids = tournament.matches?.core.watcherPlayers, !ids.isEmpty else { return [] }
        let rows = Dictionary(tournament.frozenRows.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return ids.compactMap { rows[$0] }
    }

    @ViewBuilder
    private func content(scale s: CGFloat, height: CGFloat, width: CGFloat) -> some View {
        let x = tournament.text
        if let booth = tournament.booth {
            // Phase 5 (Decision 8): the match big while it counts down, plays, and shows its result until NEXT MATCH.
            // Phase 6: once it shows a result (the final's until NEW TOURNAMENT), the bracket follows below it, so a
            // result (the final's too) can be changed from it.
            VStack(alignment: .leading, spacing: 18 * s) {
                HostDuelView(feed: booth.feed, seats: booth.seats, stage: booth.stage, catalog: tournament.catalog,
                             line: { tournament.watchLine($0, seats: booth.seats) }, text: x,
                             teamName: { tournament.teamName($0, seats: booth.seats) }, scale: s, height: height, width: width,
                             roundTitle: tournament.stageRoundLine(matchID: booth.feed.matchID),
                             ping: tournament.matches?.ping, watchers: { watcherRows },
                             watchCap: tournament.matches?.core.effectiveWatchCap ?? 0,
                             fxHits: { tournament.boothFxHits })
                if booth.feed.phase.isOver, let ladder = tournament.ladder {
                    // The bracket alone (the title and lines are the live view's), fitted to one screen; a big one
                    // scrolls sideways only, as tall as it needs, inside this vertical scroll.
                    let locked = tournament.staffLocked
                    BoothBracketView(ladder: ladder, rows: tournament.frozenRows, text: x, scale: s,
                                     correctable: { !locked && tournament.correctionSheet(matchID: $0) != nil },
                                     onCorrect: { correcting = CorrectionTarget(id: $0) },
                                     space: CGSize(width: width, height: height))
                        .padding(.vertical, Self.padV * s)
                        .background {
                            BoothBackdrop(art: "bracket").overlay { Color.black.opacity(0.3) }
                                .padding(.horizontal, -Self.padH * s)
                        }
                }
            }
        } else if tournament.tournamentID != nil, tournament.stage != .registration, let board = tournament.board {
            // Started or over, but the bracket can't be read whole: the shared title ("… STARTED" / "… OVER") alone,
            // never the registration's join steps.
            Text(board.title).font(.px(size: 34 * s, .heavy)).foregroundStyle(Palette.gold)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
        } else {
            VStack(spacing: 16 * s) {
                // The sidebar is open by default, so the detail can be narrow (iPad portrait): wrap and shrink to fit.
                Text(x.idleTitle).font(.px(size: 44 * s, .heavy)).foregroundStyle(Palette.gold)
                    .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.5)
                    .accessibilityAddTraits(.isHeader)
                Text(tournament.tournamentID == nil ? x.idleLine : x.opening)
                    .font(.px(size: 22 * s, .bold)).foregroundStyle(Palette.text).multilineTextAlignment(.center)
                if let line = tournament.launchLine {
                    Text(line).font(.px(size: 18 * s, .bold)).foregroundStyle(Palette.warn).multilineTextAlignment(.center)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 80 * s)
        }
    }
}

private extension TourneyWatchPhase {
    /// The booth shows a result (a winner or the replay line), not a countdown or live play.
    var isOver: Bool {
        switch self {
        case .finished, .replay: true
        case .waiting, .called, .countdown, .live: false
        }
    }
}
