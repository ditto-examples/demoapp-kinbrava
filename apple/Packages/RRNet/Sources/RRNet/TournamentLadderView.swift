import SwiftUI

/// The phone's ladder of a started tournament (phase 3), in place of the hero shelf, status line and buttons: one
/// stacked column on every device and orientation. The headline (gold while in or champion), the 2v2 partner, the next
/// match, the champion, YOUR PATH (this phone's matches) and ALL MATCHES (every round as text rows). Every word comes
/// from the shared `Ladder.phone` and `PhoneText` through `TournamentClient.ladder` / `text`; no ids are shown.
/// Android twin: `TournamentScreens.kt` (Task 8).
struct TournamentLadderView: View {
    let ladder: TourneyPhoneLadder
    let text: TourneyPhoneText
    /// Phase 6 (Decision 7): "The booth changed your last result: …" / "The booth will replay your last match."
    /// (`TournamentClient.correction`), under the headline; nil: none.
    var correction: String? = nil
    /// Phase 7 Task 8 (M8): `TournamentClient.correctionSerial` and `correctionToAnnounce`: VoiceOver hears each
    /// correction once, not again each time the ladder appears.
    var correctionSerial = 0
    var announceCorrection: () -> String? = { nil }
    /// Phase 5: WATCH (shown while the ladder offers it, `canWatch`).
    var onWatch: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(text.ladder).font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                .accessibilityAddTraits(.isHeader)
            Text(ladder.line).font(.px(.callout, .bold))
                .foregroundStyle(ladder.state == .inBracket || ladder.state == .champion ? Palette.gold : Palette.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.updatesFrequently)
            // Phase 6: the booth changed my last result.
            if let correction {
                Text(correction).font(.px(.callout, .bold)).foregroundStyle(Palette.warn)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.updatesFrequently)
            }
            // Phase 4: someone else's match is live ("Now playing: Vex against Mara").
            if let now = ladder.nowLine { line(now) }
            // Phase 5: watch the match being played, read-only (the existing button frame; no icon until art is approved).
            if ladder.canWatch, let onWatch {
                TourneyActionButton(title: text.watch, icon: nil, tint: nil, action: onWatch)
            }
            if let partner = ladder.partnerLine { line(partner) }
            if let next = ladder.nextLine { line(next) }
            if let champion = ladder.championLine {
                HStack(spacing: 8) {
                    if let art = UIArt.icon("tourney_champion") {
                        Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit().frame(width: 32, height: 32)
                    }
                    Text(champion).font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            if !ladder.path.isEmpty {
                heading(text.yourPath, icon: nil)
                ForEach(ladder.path) { m in
                    MatchRow(match: m, round: roundTitle(of: m), upNext: text.upNext, against: text.against, won: text.won, framed: true)
                }
            }
            heading(text.allMatches, icon: "tourney_ladder")
            ForEach(Array(ladder.rounds.enumerated()), id: \.offset) { _, round in
                Text(round.title).font(.px(.caption, .bold)).foregroundStyle(Palette.muted).padding(.top, 2)
                ForEach(round.matches) { m in MatchRow(match: m, round: nil, upNext: text.upNext, against: text.against, won: text.won, framed: false) }
            }
        }
        // Final review M8: VoiceOver hears the booth's correction, as Android's polite live region says it;
        // `updatesFrequently` alone announces nothing. Phase 7 Task 8: once per correction (the client decides,
        // `TourneyCorrectionAnnouncer`), so the kept line is not said again when the ladder reappears; `initial` still
        // says one that arrived while the ladder was off screen.
        .onChange(of: correctionSerial, initial: true) {
            if let line = announceCorrection() { AccessibilityNotification.Announcement(line).post() }
        }
    }

    private func line(_ s: String) -> some View {
        Text(s).font(.px(.callout, .bold)).foregroundStyle(Palette.text).fixedSize(horizontal: false, vertical: true)
    }

    private func heading(_ s: String, icon: String?) -> some View {
        HStack(spacing: 8) {
            if let icon, let art = UIArt.icon(icon) {
                Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit().frame(width: 28, height: 28)
            }
            Text(s).font(.px(.callout, .bold)).foregroundStyle(Palette.gold).accessibilityAddTraits(.isHeader)
        }
        .padding(.top, 6)
    }

    private func roundTitle(of m: TourneyLadderMatch) -> String? {
        ladder.rounds.first { $0.matches.contains { $0.id == m.id } }?.title
    }
}

/// "ROUND 1 · Vex against Mara": the winner gold with a check, the loser muted; the match to play now carries the "Up next"
/// tag. A name that isn't known yet ("Winner of Vex / Mara") is plain. The word between the names is the shared `against`.
private struct MatchRow: View {
    let match: TourneyLadderMatch
    let round: String?
    let upNext: String
    let against: String
    let won: String
    let framed: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            if match.next { Text(upNext).font(.px(.caption, .bold)).foregroundStyle(Palette.gold) }
            line.fixedSize(horizontal: false, vertical: true)
            // Phase 6: "Mara beat Vex by forfeit" (shared `LadderMatch.line`).
            if let note = match.line {
                Text(note).font(.px(.caption, .bold)).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(framed ? 10 : 0)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { if framed { Palette.panel.clipShape(RoundedRectangle(cornerRadius: 10)) } }
        .overlay { if framed && match.next { RoundedRectangle(cornerRadius: 10).stroke(Palette.gold, lineWidth: 2) } }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
    }

    /// The row read aloud: the winner is followed by the shared "won" (the check mark is only a picture).
    private var spoken: String {
        let a = match.winner == .a ? "\(match.a), \(won)" : match.a
        let b = match.winner == .b ? "\(match.b), \(won)" : match.b
        return [round, match.next ? upNext : nil, "\(a) \(against) \(b)", match.line].compactMap { $0 }.joined(separator: ", ")
    }

    /// One wrapping line: "ROUND 1 · Bot Kael against Vex" (winner gold with a check, loser muted).
    private var line: Text {
        var t = Text("")
        if let round { t = t + Text("\(round) · ").font(.px(.callout)).foregroundColor(Palette.muted) }
        return t + name(match.a, .a) + Text(" \(against) ").font(.px(.callout)).foregroundColor(Palette.muted) + name(match.b, .b)
    }

    private func name(_ s: String, _ side: TourneySide) -> Text {
        let won = match.winner == side
        let lost = match.winner != nil && !won
        var t = Text(s).font(.px(.callout, .bold)).foregroundColor(won ? Palette.gold : lost ? Palette.muted : Palette.text)
        if won { t = t + Text(" ") + Text(Image(systemName: "checkmark.circle.fill")).foregroundColor(Palette.gold) }
        return t
    }
}

/// The phone's watch screen (phase 5, Decision 7): while a watched match counts down, is live or shows its result, the
/// duel screen read-only (side A in the party card, side B as the opponent, "Watching: {a} against {b}" in the hand's
/// place, the newest neutral hit line in the Message card), STOP WATCHING under it. Otherwise one card: connecting, the
/// full line, the called match's row or the waiting line, with the ladder's "Now playing" line under it, then STOP
/// WATCHING. One stacked column; every word from the shared `PhoneText` / `Watch` (hero names, never slots).
/// Android twin: `TournamentScreens.kt` (Task 6).
struct TourneyWatchScreen: View {
    let match: TourneyMatchClient
    let text: TourneyPhoneText
    /// The ladder's "Now playing: …" line.
    let nowLine: String?
    let table: TableClient
    let layout: PlayerLayout
    let tablet: Bool
    let onStop: () -> Void

    /// The duel shows from the countdown to the end of the result.
    private var showsDuel: Bool {
        guard match.step == .watching, let phase = match.core.feed?.phase else { return false }
        switch phase {
        case .countdown, .live, .finished, .replay: return true
        case .waiting, .called: return false
        }
    }

    var body: some View {
        if showsDuel {
            VStack(spacing: 8) {
                DuelSceneView(model: match, table: table, layout: layout, tablet: tablet, watchRow: match.watchRow)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
                stop
            }
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    card
                    stop
                }
                .padding(.bottom, 12)
            }
            .scrollBounceBehavior(.basedOnSize)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
    }

    /// The line while no duel shows: connecting, full, the called match, or waiting; then "Now playing".
    private var card: some View {
        let (line, color): (String, Color) = switch match.step {
        case .watchFull: (text.watchFull, Palette.warn)
        case .watching where match.core.feed?.phase == .called: (match.watchRow ?? text.watchWaiting, Palette.text)
        case .watching: (text.watchWaiting, Palette.text)
        default: (text.connecting, Palette.muted)
        }
        return VStack(alignment: .leading, spacing: 8) {
            Text(text.watch).font(.px(.callout, .bold)).foregroundStyle(Palette.gold).accessibilityAddTraits(.isHeader)
            Text(line).font(.px(.callout, .bold)).foregroundStyle(color).fixedSize(horizontal: false, vertical: true)
            if let nowLine {
                Text(nowLine).font(.px(.callout)).foregroundStyle(Palette.text).fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.updatesFrequently)
    }

    private var stop: some View {
        TourneyActionButton(title: text.stopWatching, icon: nil, tint: Palette.warn, action: onStop)
    }
}
