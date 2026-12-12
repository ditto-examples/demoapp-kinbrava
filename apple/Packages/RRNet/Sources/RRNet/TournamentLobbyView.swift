import SwiftUI
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

/// The phone's PvP Tournament lobby (phase 2: registration), one stacked column on every device and orientation in the
/// Arena lobby's style, on the flat Arena background (PlayerView): the hero shelf, the open tournaments as cards (tap
/// to select; one that needs an update is greyed), the selected tournament's status line, then 1v1 REGISTER or
/// WITHDRAW, or 2v2 the team line, a waiting team's code (monospaced, as claim codes) with "Give this code to your
/// partner", CREATE A TEAM, the TEAM CODE field with JOIN A TEAM, PLAY SOLO, LEAVE TEAM and WITHDRAW, as the shared
/// rule allows. Every word comes from the shared `Registration` through `TournamentClient` (`text`, `lobby`, `status`,
/// `notice`); the fill line is on the card only. Android twin: `TournamentScreen`.
struct TournamentLobbyView<Shelf: View>: View {
    let tournament: TournamentClient
    /// The selected hero on the shelf (REGISTER enters it).
    let hero: HeroCharacter?
    /// The duel's class and portrait (the selected hero), and its layout (PlayerView).
    let table: TableClient
    let layout: PlayerLayout
    let tablet: Bool
    /// The "YOUR HEROES" shelf from PlayerView.
    @ViewBuilder let shelf: () -> Shelf
    /// The TEAM CODE field (`TournamentClient.typedCode` as typed).
    @State private var typedCode = ""

    var body: some View {
        let match = tournament.matchClient
        if match.running, match.isLive || match.countdownUntil != nil {
            // Phase 4: my match's countdown and duel, on the Arena's duel screen (one column).
            DuelSceneView(model: match, table: table, layout: layout, tablet: tablet)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        } else if match.watching || tournament.watching, let x = tournament.text {
            // Phase 5: watching a match read-only (Decision 7); STOP WATCHING and Back go back to the ladder.
            TourneyWatchScreen(match: match, text: x, nowLine: tournament.nowLine, table: table, layout: layout, tablet: tablet) {
                tournament.stopWatching()
            }
        } else {
            // Scrolls when the screen is short (closed foldable, phone in landscape).
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    // Phase 4: YOU'RE UP (connecting, ready) or the match's result, above the ladder.
                    if match.running, let x = tournament.text { TourneyMatchCard(match: match, up: tournament.up, text: x) }
                    // A started tournament's ladder takes the shelf's place (the hero is frozen into the bracket).
                    if tournament.ladder == nil, !match.running { shelf() }
                    // The words arrive with the rule adapter, once Ditto has started.
                    if let x = tournament.text { content(x) }
                }
                .padding(.bottom, 12)
            }
            .scrollBounceBehavior(.basedOnSize)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
    }

    private func content(_ x: TourneyPhoneText) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(x.heading).font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                .accessibilityAddTraits(.isHeader)
            if tournament.lobby.isEmpty {
                Text(x.empty).font(.px(.callout)).foregroundStyle(Palette.muted)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(12).frame(maxWidth: .infinity, alignment: .leading)
                    .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
            }
            ForEach(tournament.lobby) { item in
                TournamentCard(item: item, selected: item.id == tournament.selectedID) { tournament.selectedID = item.id }
            }
            if let ladder = tournament.ladder {
                TournamentLadderView(ladder: ladder, text: x, correction: tournament.correction,
                                     correctionSerial: tournament.correctionSerial,
                                     announceCorrection: { tournament.correctionToAnnounce() }) { tournament.watch() }
            } else if tournament.started {
                // Started, but its bracket can't be read whole: the card's line is all there is to say.
                EmptyView()
            } else if let status = tournament.status {
                Text(status.line).font(.px(.callout, .bold))
                    .foregroundStyle(Self.color(status.state))
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.updatesFrequently)
                if tournament.selected?.format == .twoVTwo, let line = status.teamLine {
                    Text(line).font(.px(.callout, .bold)).foregroundStyle(Self.teamColor(status.teamState))
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityAddTraits(.updatesFrequently)
                }
                // The notice sits with the status and team lines, above the buttons: below them it fell off a phone's
                // first screen (a demoted 2v2 phone saw only "Solo: …"). Same order on Android.
                notice
                if let item = tournament.selected {
                    if item.format == .oneVOne { buttons(status, x) } else { teamButtons(status, x) }
                }
            } else {
                notice
            }
        }
    }

    /// The rule's one-off line ("That team is already full. You're registered solo.", "No team with that code.").
    @ViewBuilder
    private var notice: some View {
        if let notice = tournament.notice {
            Text(notice).font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// In: green; not yet: plain; anything that keeps this phone out (full, removed, needs update, closed): orange.
    private static func color(_ state: TourneyEntryState) -> Color {
        switch state {
        case .registered: Palette.ok
        case .notRegistered: Palette.text
        case .full, .removed, .needsUpdate, .closed: Palette.warn
        }
    }

    /// 1v1: WITHDRAW while the entry can be withdrawn (registered or on the waiting list), else REGISTER (off unless
    /// the shared rule allows it).
    @ViewBuilder
    private func buttons(_ status: TourneyPhoneStatus, _ x: TourneyPhoneText) -> some View {
        if status.canWithdraw {
            TourneyActionButton(title: x.withdraw, icon: "tourney_withdraw", tint: Palette.warn) { tournament.withdraw() }
                .disabled(tournament.writing)
        } else {
            TourneyActionButton(title: x.register, icon: "tourney_register", tint: nil) {
                if let hero { tournament.register(hero: hero) }
            }
            .disabled(!status.canRegister || hero == nil || tournament.writing)
        }
    }
}

extension TournamentLobbyView {
    /// 2v2 (the team line and the notice are drawn above, in `content`): a waiting team's code with "Give this code
    /// to your partner", then the choices the shared rule allows. CREATE / JOIN / PLAY SOLO show before registering (greyed
    /// without a hero) and while solo, waiting or demoted; never in a team; CREATE is greyed while waiting. LEAVE TEAM in a team or waiting; WITHDRAW
    /// while registered.
    @ViewBuilder
    func teamButtons(_ status: TourneyPhoneStatus, _ x: TourneyPhoneText) -> some View {
        let writing = tournament.writing
        if status.teamState == .waitingForPartner, !status.teamCode.isEmpty {
            VStack(spacing: 4) {
                // Monospaced, as claim codes (guide 10): in Pixelify some letters look alike.
                Text(status.teamCode).font(.system(size: 40, weight: .bold, design: .monospaced)).tracking(6)
                    .foregroundStyle(Palette.gold)
                    .accessibilityLabel(status.teamCode.map(String.init).joined(separator: " "))
                Text(x.giveCode).font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
            }
            .padding(12).frame(maxWidth: .infinity)
            .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        }
        if status.canPickTeam || status.state == .notRegistered {
            let enabled = status.canPickTeam && hero != nil && !writing
            // CREATE is off while waiting with a code (`canCreateTeam`): a new code would replace the one given out.
            TourneyActionButton(title: x.createTeam, icon: "tourney_team_create", tint: nil) {
                if let hero, tournament.createTeam(hero: hero) { typedCode = "" }
            }
            .disabled(!(status.canCreateTeam && hero != nil && !writing))
            TeamCodeField(text: $typedCode, placeholder: x.codeLabel, accessibilityLabel: x.codeAccessibility, enabled: enabled,
                          filter: tournament.typedCode, onSubmit: join)
                .padding(.horizontal, 10)
                .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.muted.opacity(0.35), lineWidth: 1.5))
            TourneyActionButton(title: x.joinTeam, icon: "tourney_team_join", tint: nil) { join() }
                .disabled(!enabled || typedCode.isEmpty)
            TourneyActionButton(title: x.playSolo, icon: "tourney_solo", tint: nil) {
                if let hero, tournament.playSolo(hero: hero) { typedCode = "" }
            }
            .disabled(!status.canPlaySolo || hero == nil || writing)
        }
        if status.canLeaveTeam {
            TourneyActionButton(title: x.leaveTeam, icon: "tourney_leave_team", tint: Palette.warn) {
                if tournament.leaveTeam() { typedCode = "" }
            }
            .disabled(writing)
        }
        if status.canWithdraw {
            TourneyActionButton(title: x.withdraw, icon: "tourney_withdraw", tint: Palette.warn) { tournament.withdraw() }
                .disabled(writing)
        }
    }

    private func join() {
        guard let hero, !typedCode.isEmpty else { return }
        if tournament.joinTeam(code: typedCode, hero: hero) == .ok { typedCode = "" }
    }

    /// In a team: green; demoted (the team was full): orange; waiting or solo: plain.
    static func teamColor(_ state: TourneyTeamState) -> Color {
        switch state {
        case .team: Palette.ok
        case .demoted: Palette.warn
        case .none, .waitingForPartner, .partnerOnWaitingList, .solo: Palette.text
        }
    }
}

/// The TEAM CODE field: the system monospaced font in gold, centred; the placeholder in the pixel font, muted (as
/// Android's); both scale with Dynamic Type on iOS. Every change goes through `filter` (the shared
/// `Registration.typedCode`) before the field shows it, with the caret at the end (a 4-letter code is typed at its end).
/// Return is Go and joins (`onSubmit`), as Android's Go action. A SwiftUI TextField re-filtered in its binding or
/// onChange kept showing the raw text, or lost keys, while being edited, so each platform's own text field is used:
/// - iOS: `UITextField`; its delegate filters in `shouldChangeCharactersIn` (typed keys, a fast burst, a paste) and an
///   `.editingChanged` target re-filters whatever bypasses the delegate (dictation, Scribble, a suggestion tap).
/// - macOS: `NSTextField`; `controlTextDidChange` filters the field editor's text as it changes.
private struct TeamCodeField: View {
    @Binding var text: String
    let placeholder: String
    let accessibilityLabel: String
    let enabled: Bool
    let filter: (String) -> String
    let onSubmit: () -> Void

    var body: some View {
        CodeTextField(text: $text, placeholder: placeholder, enabled: enabled, filter: filter, onSubmit: onSubmit)
            .fixedSize(horizontal: false, vertical: true)
            .frame(minHeight: 56)
            .accessibilityLabel(accessibilityLabel)
    }
}

#if os(iOS)
private struct CodeTextField: UIViewRepresentable {
    @Binding var text: String
    let placeholder: String
    let enabled: Bool
    let filter: (String) -> String
    let onSubmit: () -> Void

    func makeUIView(context: Context) -> UITextField {
        let f = UITextField()
        f.delegate = context.coordinator
        f.addTarget(context.coordinator, action: #selector(Coordinator.editingChanged(_:)), for: .editingChanged)
        f.font = UIFontMetrics(forTextStyle: .title1).scaledFont(for: .monospacedSystemFont(ofSize: 28, weight: .bold))
        f.adjustsFontForContentSizeCategory = true
        f.textColor = UIColor(Palette.gold)
        f.tintColor = UIColor(Palette.gold)
        f.textAlignment = .center
        f.autocapitalizationType = .allCharacters
        f.autocorrectionType = .no
        f.spellCheckingType = .no
        f.smartInsertDeleteType = .no
        f.keyboardType = .asciiCapable
        f.keyboardAppearance = .dark
        f.returnKeyType = .go
        f.setContentHuggingPriority(.defaultLow, for: .horizontal)
        f.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        f.setContentHuggingPriority(.required, for: .vertical)
        return f
    }

    func updateUIView(_ f: UITextField, context: Context) {
        context.coordinator.parent = self
        if f.text != text { context.coordinator.show(text, in: f) } // cleared by the lobby after a write
        f.isEnabled = enabled
        f.alpha = enabled ? 1 : 0.55
        // Rebuilt on every update: an attributed placeholder's font doesn't follow Dynamic Type by itself.
        PixelFont.register()
        let base = UIFont(name: PixelFont.name(.bold), size: 16) ?? UIFont.boldSystemFont(ofSize: 16)
        f.attributedPlaceholder = NSAttributedString(string: placeholder, attributes: [
            .font: UIFontMetrics(forTextStyle: .callout).scaledFont(for: base, compatibleWith: f.traitCollection),
            .foregroundColor: UIColor(Palette.muted),
            .ligature: 0,
        ])
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    @MainActor
    final class Coordinator: NSObject, UITextFieldDelegate {
        var parent: CodeTextField
        init(_ parent: CodeTextField) { self.parent = parent }

        /// Shows `filtered` (set here, synchronously, so the next key builds on what is shown), drops the undo steps of
        /// the raw text, and puts the caret at the end, again after UIKit has finished the edit in progress (a paste
        /// places its own caret once the delegate returns).
        func show(_ filtered: String, in f: UITextField) {
            f.text = filtered
            f.undoManager?.removeAllActions()
            Self.caretToEnd(f)
            DispatchQueue.main.async { Self.caretToEnd(f) }
        }

        private static func caretToEnd(_ f: UITextField) {
            f.selectedTextRange = f.textRange(from: f.endOfDocument, to: f.endOfDocument)
        }

        func textField(_ f: UITextField, shouldChangeCharactersIn range: NSRange, replacementString string: String) -> Bool {
            let current = f.text ?? ""
            guard let r = Range(range, in: current) else { return false }
            let filtered = parent.filter(current.replacingCharacters(in: r, with: string))
            show(filtered, in: f)
            parent.text = filtered
            return false
        }

        /// The safety net: text that reached the field without the delegate (dictation, Scribble, a suggestion tap).
        @objc func editingChanged(_ f: UITextField) {
            guard f.markedTextRange == nil else { return } // still composing
            let raw = f.text ?? ""
            let filtered = parent.filter(raw)
            if filtered != raw { show(filtered, in: f) }
            if parent.text != filtered { parent.text = filtered }
        }

        func textFieldShouldReturn(_ f: UITextField) -> Bool {
            parent.onSubmit()
            return true
        }
    }
}
#elseif os(macOS)
private struct CodeTextField: NSViewRepresentable {
    @Binding var text: String
    let placeholder: String
    let enabled: Bool
    let filter: (String) -> String
    let onSubmit: () -> Void

    func makeNSView(context: Context) -> NSTextField {
        let f = NSTextField()
        f.delegate = context.coordinator
        f.isBordered = false
        f.drawsBackground = false
        f.focusRingType = .none
        f.alignment = .center
        f.font = .monospacedSystemFont(ofSize: 28, weight: .bold)
        f.textColor = NSColor(Palette.gold)
        f.usesSingleLineMode = true
        f.lineBreakMode = .byClipping
        f.setContentHuggingPriority(.defaultLow, for: .horizontal)
        f.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        PixelFont.register()
        f.placeholderAttributedString = NSAttributedString(string: placeholder, attributes: [
            .font: NSFont(name: PixelFont.name(.bold), size: 16) ?? NSFont.boldSystemFont(ofSize: 16),
            .foregroundColor: NSColor(Palette.muted),
            .ligature: 0,
        ])
        return f
    }

    func updateNSView(_ f: NSTextField, context: Context) {
        context.coordinator.parent = self
        if f.stringValue != text { f.stringValue = text } // cleared by the lobby after a write
        f.isEnabled = enabled
        f.alphaValue = enabled ? 1 : 0.55
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    @MainActor
    final class Coordinator: NSObject, NSTextFieldDelegate {
        var parent: CodeTextField
        init(_ parent: CodeTextField) { self.parent = parent }

        func controlTextDidChange(_ note: Notification) {
            guard let f = note.object as? NSTextField else { return }
            let editor = note.userInfo?["NSFieldEditor"] as? NSTextView
            guard editor?.hasMarkedText() != true else { return } // still composing
            let raw = f.stringValue
            let filtered = parent.filter(raw)
            if filtered != raw {
                f.stringValue = filtered
                editor?.undoManager?.removeAllActions()
            }
            editor?.setSelectedRange(NSRange(location: (filtered as NSString).length, length: 0))
            if parent.text != filtered { parent.text = filtered }
        }

        func control(_ control: NSControl, textView: NSTextView, doCommandBy selector: Selector) -> Bool {
            guard selector == #selector(NSResponder.insertNewline(_:)) else { return false }
            parent.onSubmit()
            return true
        }
    }
}
#endif

/// One open tournament: title, where it is ("Table 4 · DevCon", or the host's name), and the count with its fill line
/// ("5 registered · 3 more fill a bracket of 8", or "Needs update"). Gold outline when selected; greyed only when a
/// registration needs an update (it can still be selected, to read why). A started or finished card ("Started · round 1
/// of 3", "Over · Champion: Vex") is never joinable but is not greyed: it opens the ladder.
private struct TournamentCard: View {
    let item: TourneyLobbyItem
    let selected: Bool
    let onTap: () -> Void

    var body: some View {
        let greyed = item.stage == .registration && !item.joinable
        Button(action: onTap) {
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title).font(.px(.callout, .bold)).foregroundStyle(greyed ? Palette.muted : Palette.gold)
                if !item.place.isEmpty {
                    Text(item.place).font(.px(.caption)).foregroundStyle(Palette.muted)
                }
                Text(item.line).font(.px(.caption, .bold)).foregroundStyle(greyed ? Palette.muted : Palette.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
            .overlay { if selected { RoundedRectangle(cornerRadius: 10).stroke(Palette.gold, lineWidth: 2) } }
            .opacity(greyed ? 0.5 : 1)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

/// A full-width lobby button: the pixel button frame, its pixel art icon when installed (no slot while it is missing,
/// so the title stays centred), the title in gold (or `tint`); dimmed when disabled. As `PixelButton`, with art.
struct TourneyActionButton: View {
    let title: String
    let icon: String?
    let tint: Color?
    let action: () -> Void
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                if let icon, let art = UIArt.icon(icon) {
                    Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit()
                        .frame(width: 32, height: 32)
                        .saturation(isEnabled ? 1 : 0)
                }
                Text(title).font(.px(size: 19, .bold)).lineLimit(1).minimumScaleFactor(0.7)
            }
            .foregroundStyle(isEnabled ? (tint ?? Palette.gold) : Palette.muted)
            .padding(.horizontal, 30).padding(.vertical, icon.flatMap(UIArt.icon) != nil ? 14 : 20)
            .frame(maxWidth: .infinity)
            .background { FramePanel("button_frame", pixelScale: 0.45) }
            .opacity(isEnabled ? 1 : 0.55)
            .contentShape(Rectangle())
        }
        .buttonStyle(TourneyPress())
    }
}

private struct TourneyPress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.96 : 1).animation(.easeOut(duration: 0.08), value: configuration.isPressed)
            .tapSound(configuration.isPressed)
    }
}

/// Phase 4: this phone's match off the duel screen, one card in the lobby's style: "YOU'RE UP", the shared up line
/// ("Your match against Mara is next. Stay close to the booth.") and where the connection stands ("Connecting to the
/// host…", "Ready. The host starts the match."); after the duel "You won!" / "You lost." (or the replay line) for about
/// 4 s, then the ladder alone. Phase 6: a staff forfeit reads "You win: {name} forfeited." / "This match went to {name}
/// by forfeit." (`TourneyMatchClient.resultLine`), also when the booth changed the result later. Every word is the shared `PhoneText` / `Ladder.phone`. Android twin: TournamentScreens.kt.
private struct TourneyMatchCard: View {
    let match: TourneyMatchClient
    let up: TourneyPhoneUp?
    let text: TourneyPhoneText

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            switch match.step {
            case .finished(let won, let forfeit):
                // Phase 6: a forfeit names the opponent in a sentence, so it wraps at a smaller size (Decision 7).
                Text(match.resultLine ?? (won ? text.youWon : text.youLost)).font(.px(size: forfeit ? 22 : 26, .bold))
                    .foregroundStyle(won ? Palette.gold : Palette.warn)
                    .fixedSize(horizontal: false, vertical: true)
            case .replay:
                Text(text.replayed).font(.px(.title3, .bold)).foregroundStyle(Palette.text)
            // Booth ping link mode is never `running`, so this card is not drawn for it; should it be, it shows nothing.
            case .linked, .linkRefused:
                EmptyView()
            // `.watching` / `.watchFull` are the watch screen's (`TourneyWatchScreen`), never this card's.
            case .connecting, .ready, .countdown, .live, .watching, .watchFull:
                HStack(spacing: 8) {
                    if let art = UIArt.icon("tourney_1v1") {
                        Image(decorative: art, scale: 1).resizable().interpolation(.none).scaledToFit().frame(width: 32, height: 32)
                    }
                    Text(text.youreUp).font(.px(size: 26, .bold)).foregroundStyle(Palette.gold)
                }
                if let up { Text(up.line).font(.px(.callout, .bold)).foregroundStyle(Palette.text) }
                Text(match.step == .ready ? text.readyWait : text.connecting).font(.px(.callout))
                    .foregroundStyle(match.step == .ready ? Palette.ok : Palette.muted)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.gold, lineWidth: 2))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.updatesFrequently)
    }
}
