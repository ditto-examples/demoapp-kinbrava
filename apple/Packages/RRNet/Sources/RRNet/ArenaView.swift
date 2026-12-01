import SwiftUI

/// The Arena screen (Phase 5; the look: PvP Arena Stage 1): the lobby (create / join an open match), waiting and
/// connecting, the duel (its countdown included) and the result. Every phase uses the Message card and sits on the flat
/// Arena background (PlayerView). The arena (`ArenaStage`) comes from the match document's seed, or the
/// `RR_ARENA_STAGE` switch for this launch (`ArenaClient.stage`). Android twin: `ArenaScreen` in MainActivity.kt.
struct ArenaView<Shelf: View>: View {
    let arena: ArenaClient
    @Bindable var table: TableClient   // class + portrait choice (from the selected hero)
    let layout: PlayerLayout
    /// A tablet-sized window (smallest side ≥ `ArenaDuelLayout.tabletSwDp`): the duel's column fills the width.
    let tablet: Bool
    /// A hero is selected (you can't create or join a match without one).
    let hasHero: Bool
    /// For the prize code card on the result (the synced records).
    var status: DittoStatus?
    /// The "YOUR HEROES" shelf from PlayerView.
    @ViewBuilder let shelf: () -> Shelf

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch arena.phase {
            case .lobby:
                // Scrolls when the screen is short (closed foldable, phone in landscape).
                ScrollView { lobby.padding(.bottom, 12) }.scrollBounceBehavior(.basedOnSize)
            case .waiting(let id):
                waiting(ArenaMessage.lines(phase: .waiting, stage: arena.stage, countdownS: 0, opponentName: nil, lastLine: nil, matchId: id))
            case .connecting:
                waiting(ArenaMessage.lines(phase: .connecting, stage: arena.stage, countdownS: 0, opponentName: arena.opponent?.name, lastLine: nil))
            // One call site for both, so the arena and the opponent stay put when the countdown goes live.
            case .countdown, .live:
                ArenaDuelView(arena: arena, table: table, layout: layout, tablet: tablet)
                    // The duel's game pieces stop growing at the fight's cap, as in Raid.
                    .dynamicTypeSize(...PlayerView.fightTextCap)
            case .finished(let outcome): result(outcome)
            }
            if arena.phase != .lobby, let error = arena.error { Text(error).foregroundStyle(Palette.warn).font(.px(.caption)) }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    // MARK: Lobby

    private var lobby: some View {
        VStack(alignment: .leading, spacing: 12) {
            shelf()
            PixelButton("CREATE A 1V1 MATCH", icon: "plus") {
                arena.create(classID: table.classID, portraitID: table.portraitID)
            }
            .disabled(arena.catalogCards == nil || !arena.online || !hasHero)
            // 2v2 isn't built yet: the button is shown and does nothing.
            PixelButton("CREATE A 2V2 MATCH", icon: "plus") {}
                .accessibilityHint("Not available yet")
            // Attached without Ditto (it failed to start): CREATE would do nothing, so say why. Android twin: ArenaLobby.
            if arena.catalogCards != nil, !arena.online {
                Text(ArenaOffline.line(dittoError: status?.error))
                    .font(.px(.caption)).foregroundStyle(Palette.warn)
            }
            // "OPEN MATCHES NEARBY", and "None yet…" while there is none, in the Message card.
            ArenaMessageCard(lines: ArenaMessage.lines(phase: .lobby, stage: arena.stage, countdownS: 0, opponentName: nil, lastLine: nil,
                                                       openCount: arena.openMatches.count), firstColor: Palette.gold)
            ForEach(arena.openMatches) { match in
                // A match with a different rules (balance) version is greyed out and can't be joined (ArenaLobbyRules).
                Button {
                    if hasHero, match.joinable { arena.join(match, classID: table.classID, portraitID: table.portraitID) }
                } label: {
                    HStack {
                        PortraitBadge(id: match.creatorPortrait, size: 36)
                        VStack(alignment: .leading) {
                            Text(match.creatorName).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                            Text("\(match.creatorClass.capitalized) · match \(match.matchID)").font(.px(.caption)).foregroundStyle(Palette.muted)
                        }
                        Spacer()
                        if match.joinable {
                            Text("Join").font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                        } else {
                            Text("needs update").font(.px(.callout, .bold)).foregroundStyle(Palette.muted)
                        }
                    }
                    .padding(10)
                    .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
                    .opacity(match.joinable ? 1 : 0.5)
                }
                .buttonStyle(.plain)
                .disabled(!match.joinable)
            }
            if let error = arena.error { Text(error).foregroundStyle(Palette.warn).font(.px(.caption)) }
        }
    }

    /// WAITING / CONNECTING: the Message card and Cancel (marks a waiting match document cancelled).
    private func waiting(_ lines: [String]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            ArenaMessageCard(lines: lines, firstColor: Palette.gold)
            Button("Cancel", role: .cancel) { arena.leave() }.buttonStyle(.bordered)
        }
    }

    // MARK: Result

    /// The Message card (VICTORY / DEFEAT / DRAW and both HPs), then the prize code, then "Back to the lobby".
    private func result(_ outcome: ArenaOutcome) -> some View {
        let me = arena.me, o = arena.opponent
        let detail = me.flatMap { me in o.map { o in
            "You \(NumberText.grouped(me.hp))/\(NumberText.grouped(me.maxHp)) HP · \(o.name) \(NumberText.grouped(o.hp))/\(NumberText.grouped(o.maxHp)) HP"
        } }
        let (phase, color): (ArenaMessagePhase, Color) = switch outcome {
        case .win: (.won, Palette.gold)
        case .lose: (.lost, Palette.warn)
        case .draw: (.draw, Palette.text)
        }
        return ScrollView {
            VStack(spacing: 12) {
                ArenaMessageCard(lines: ArenaMessage.lines(phase: phase, stage: arena.stage, countdownS: 0, opponentName: o?.name,
                                                           lastLine: nil, detail: detail),
                                 accent: outcome == .draw ? arenaMessageAmber : color, firstColor: color)
                if let claim = arena.lastClaim, let status { ClaimCodeCard(claim: claim, status: status, compact: layout.tight) }
                Button("Back to the lobby") { arena.leave() }.buttonStyle(.borderedProminent)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, layout.tight ? 4 : 16)
        }
        .scrollBounceBehavior(.basedOnSize)
    }
}

/// The duel (and its countdown) in the design's order, top to bottom (PvP Arena Stage 1, option B): the Message card,
/// the arena backdrop with the opponent(s) in it, the action bar (0 pt in Stage 1), your hand, and your party with the
/// big power gauge. Always one column (user, 2026-11-22), every iPhone and iPad in every orientation; sizes from
/// `ArenaDuelLayout` (unit tested, the same rules and numbers as Android's `ArenaDuel`).
/// Phase 5: a watched tournament match (`arena.spectating`) is read-only: no drag, tap or aim, the Message card shows the
/// neutral hit line (`watchLine`), the hand's row says who is watched (`watchRow`), and the party card is side A's hero.
struct ArenaDuelView: View {
    /// The Arena's `ArenaClient`, or a tournament match's `TourneyMatchClient`.
    let arena: any DuelModel
    let table: TableClient
    let layout: PlayerLayout
    let tablet: Bool
    /// While spectating: "Watching: {a} against {b}" in the hand's place.
    var watchRow: String? = nil
    @State private var selected: UInt32?
    @State private var dragging: UInt32?
    @State private var dragOffset: CGSize = .zero
    /// The opponent card on screen (global): a card dropped on it is cast.
    @State private var opponentFrame: CGRect = .zero
    /// The Message card's height as laid out: its text scale for the layout (it stops at `messageTextCap`).
    @State private var messageHeight: CGFloat = 0
    /// The duel's text scale (under the fight's cap): the large party cards grow with it.
    @ScaledMetric(relativeTo: .body) private var fontScale: CGFloat = 1

    private var gap: CGFloat { CGFloat(ArenaDuelLayout.gapDp) }

    var body: some View {
        GeometryReader { geo in
            let stage = arena.stage
            let messageScale = messageHeight > 0 ? max(1, Double(messageHeight - 3) / Double(FightMessage.Layout.cardHeight)) : 1
            let d = ArenaDuelLayout.of(widthDp: Int(geo.size.width), heightDp: Int(geo.size.height), messageScale: messageScale,
                                       fontScale: Double(fontScale), tight: layout.tight, partySize: 1 + arena.teammates.count,
                                       fillWidth: tablet)
            let split = d.split
            // The arena takes exactly what is left (Android: `weight(1f)`): the Message card as laid out, the gaps, the
            // hand and the party at their sizes. Its contents never size it (they're overlays, clipped).
            let messageH = messageHeight > 0 ? messageHeight : CGFloat(split.message)
            let backdropHeight = max(0, geo.size.height - messageH - 3 * gap - CGFloat(split.actions + split.hand + split.party))
            VStack(spacing: 0) {
                message(stage)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { messageHeight = $0 }
                Spacer().frame(height: gap)
                // Compact and large go by the arena's real height (what is left), as Android's split-derived rule meant.
                backdrop(stage, compact: backdropHeight < 210, large: d.large && backdropHeight >= 240, columnWidth: d.columnWidth)
                    .frame(height: backdropHeight)
                Spacer().frame(height: gap)
                Color.clear.frame(height: CGFloat(split.actions)) // the action bar (Stage 2)
                hand(cardMaxWidth: CGFloat(d.cardMaxWidth), cardMaxHeight: CGFloat(d.cardMaxHeight))
                    .frame(height: CGFloat(split.hand))
                    .zIndex(1) // a dragged card passes over the arena, not under
                Spacer().frame(height: gap)
                ArenaPartyArea(stage: stage, members: members, catalog: arena.catalogCards, large: d.large)
                    .frame(height: CGFloat(split.party))
            }
            .frame(width: CGFloat(d.columnWidth))
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        }
        // A fold or rotation mid-drag rebuilds the hand without an `onEnded`: reset the drag.
        .onChange(of: layout) {
            guard dragging != nil else { return }
            dragging = nil
            dragOffset = .zero
            arena.endAim()
        }
    }

    // MARK: Message

    @ViewBuilder
    private func message(_ stage: ArenaStage) -> some View {
        if let until = arena.countdownUntil {
            // "Lava Bridge — 3": whole seconds, at least 1. A tournament match: "Lava Bridge" / "Starting in 3".
            TimelineView(.periodic(from: .now, by: 0.25)) { context in
                let secs = Int(until.timeIntervalSince(context.date).rounded(.up))
                let lines = arena.countdownLine.map { [stage.name, $0.replacingOccurrences(of: "{n}", with: "\(max(1, secs))")] }
                    ?? ArenaMessage.lines(phase: .countdown, stage: stage, countdownS: secs, opponentName: nil, lastLine: nil)
                ArenaMessageCard(lines: lines, accent: Palette.gold, firstColor: Palette.gold)
            }
        } else if arena.spectating {
            // Watching: the newest neutral hit line, the winner, or the replay line (never how to cast).
            // VoiceOver hears only the winner line, not every hit (final fix wave, M4), and once per match and result
            // (Task 6): keyed on `watchWinnerKey`, so the names filling in (class → hero) don't announce it again.
            ArenaMessageCard(lines: [arena.watchLine ?? stage.name], firstColor: arena.isLive ? Palette.text : Palette.gold)
                .onChange(of: arena.watchWinnerKey) { _, key in
                    if key != nil, arena.watchWinner, let line = arena.watchLine { AccessibilityNotification.Announcement(line).post() }
                }
        } else {
            // The newer of the last hit on you and your last cast (by `seq`, `ArenaFeedback`), then how to cast.
            let hit = arena.lastHitTaken
            let newest = ArenaFeedback.newest(hit: hit, result: arena.lastResult, seq: \.seq)
            let isHit = newest != nil && newest == hit
            let color = newest.map { isHit ? Palette.warn : ($0.good ? Palette.gold : Palette.warn) } ?? Palette.muted
            ArenaMessageCard(lines: ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0, opponentName: arena.opponent?.name,
                                                       lastLine: newest?.text, selected: selected != nil),
                             firstColor: color)
        }
    }

    // MARK: Arena

    /// The arena: its name and the match clock along the top, the opponent(s) standing at the bottom. `compact`: a short
    /// backdrop, smaller opponent cards. More than one opponent (the 2v2 mock): side by side, each with its HP below.
    private func backdrop(_ stage: ArenaStage, compact: Bool, large: Bool, columnWidth: Int) -> some View {
        let opponents = [arena.opponent].compactMap { $0 } + arena.otherOpponents
        let narrow = columnWidth < 560
        return ArenaArtView(wing: stage.wing)
            .overlay(alignment: .top) {
                HStack {
                    Text(stage.name.uppercased()).font(.px(size: 13, .bold)).foregroundStyle(Palette.text).lineLimit(1).onArtText()
                    Spacer(minLength: 8)
                    if arena.isLive {
                        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                            Text(String(format: "%d:%02d", arena.secondsLeft / 60, arena.secondsLeft % 60))
                                .font(.px(size: 18, .bold)).foregroundStyle(Palette.gold).onArtText()
                        }
                    }
                }
                .padding(.horizontal, 10).padding(.vertical, 6)
            }
            .overlay(alignment: .bottom) {
                if opponents.count <= 1 {
                    opponentCard(0, compact: compact, large: large)
                        .frame(maxWidth: large ? 520 : 360)
                        .padding(.horizontal, 12).padding(.bottom, compact ? 6 : 12)
                } else {
                    HStack(alignment: .bottom, spacing: 8) {
                        ForEach(opponents.indices, id: \.self) { i in
                            opponentCard(i, compact: compact || narrow, large: large && !narrow)
                                .frame(maxWidth: large ? 420 : 360)
                        }
                    }
                    .padding(.horizontal, 8).padding(.bottom, compact ? 6 : 12)
                }
            }
            .clipped()
            .overlay(Rectangle().strokeBorder(arenaEdge, lineWidth: 2))
    }

    /// Opponent `index` (0: `ArenaClient.opponent`, a real 1v1's only one; then `otherOpponents`) as the target: tap it
    /// to cast the picked card; a card dropped on the first one is cast. INCOMING! is re-read 10 times a second (it goes
    /// stale 500 ms after their last aim).
    @ViewBuilder
    private func opponentCard(_ index: Int, compact: Bool, large: Bool) -> some View {
        let o = index == 0 ? arena.opponent : arena.otherOpponents[safe: index - 1]
        let look = o.map(OpponentLook.init)
        Group {
            if index == 0, (arena.opponent?.incomingCard ?? 0) != 0 {
                TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                    let incoming = arena.incomingWarning
                    OpponentCardFace(opponent: look, incoming: incoming, ring: ring(incoming), compact: compact, large: large)
                }
            } else {
                OpponentCardFace(opponent: look, incoming: nil, ring: ring(nil), compact: compact, large: large)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            guard !arena.spectating else { return }
            if let id = selected, let card = arena.catalogCards?.card(id) { arena.cast(card); selected = nil }
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { if index == 0 { opponentFrame = $0 } }
        .accessibilityAddTraits(arena.spectating ? [] : .isButton)
        .accessibilityHint(arena.spectating ? "" : selected != nil ? "Casts the selected card" : "Select a card first")
    }

    private func ring(_ incoming: RaidCard?) -> Color? {
        selected != nil ? Palette.gold : incoming.map { $0.element?.color ?? Palette.gold }
    }

    // MARK: Hand

    /// The hand, a row of 4 (the hint is in the Message card), 6 pt above and below (`ArenaLayout.handDp` counts them).
    /// Before the duel (the countdown) the row is empty. Watching: the row says who is watched, and there is no hand.
    @ViewBuilder
    private func hand(cardMaxWidth: CGFloat, cardMaxHeight: CGFloat) -> some View {
        if arena.spectating {
            Text(watchRow ?? "").font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.7)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityAddTraits(.updatesFrequently)
        } else {
            cards(cardMaxWidth: cardMaxWidth, cardMaxHeight: cardMaxHeight)
        }
    }

    private func cards(cardMaxWidth: CGFloat, cardMaxHeight: CGFloat) -> some View {
        let me = arena.me
        let power = Double(me?.powerMilli ?? 0) / 1000
        let glow = arena.opponent?.glow
        return HStack(spacing: CGFloat(ArenaDuelLayout.cardGapDp)) {
            ForEach(me?.hand ?? [], id: \.self) { id in
                if let card = arena.catalogCards?.card(id) {
                    PlayingCard(card: card, affordable: Double(card.cost) <= power + 0.001, lifted: selected == id || dragging == id,
                                glowMatch: card.element != nil && glow == card.element, comboHint: false,
                                minHeight: min(layout.cardMinHeight, cardMaxHeight), maxHeight: cardMaxHeight, arena: true,
                                widthCap: cardMaxWidth)
                        .offset(dragging == id ? dragOffset : .zero)
                        .zIndex(dragging == id ? 1 : 0)
                        .onTapGesture { selected = selected == id ? nil : id }
                        .gesture(
                            DragGesture(minimumDistance: 8, coordinateSpace: .global)
                                .onChanged { v in
                                    dragging = id
                                    dragOffset = v.translation
                                    arena.aim(card: id, progress: -v.translation.height / 150)
                                }
                                .onEnded { v in
                                    // Dropped on the opponent, dragged up past the line, or flicked up.
                                    if opponentFrame.contains(v.location) || v.translation.height < -90 || v.predictedEndTranslation.height < -260 {
                                        arena.cast(card)
                                    }
                                    arena.endAim()
                                    withAnimation(.spring(duration: 0.2)) { dragOffset = .zero; dragging = nil }
                                }
                        )
                        .accessibilityElement(children: .combine)
                        .accessibilityAction(named: "Cast") { arena.cast(card) }
                }
            }
        }
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity)
    }

    // MARK: Party

    /// Your party: your teammates (2v2; only the mock today) above you. You are named by your hero's name.
    private var members: [ArenaPartyMember] {
        guard let me = arena.me else { return [] }
        let maxPower = arena.catalogCards?.powerMax ?? 10
        let team = arena.teammates.map {
            ArenaPartyMember(name: $0.name, portraitID: $0.portraitID, classID: $0.classID, hp: $0.hp, maxHp: $0.maxHp,
                             powerMilli: $0.powerMilli, maxPower: maxPower, isMe: false)
        }
        let chips = ArenaChip.statuses(weakness: me.weakness, glowing: me.glowing, shielded: me.shielded, reflecting: me.reflecting,
                                       poisoned: me.poisoned, marked: me.marked)
        // Watching: side A's hero, not this phone's.
        let look = arena.partyLook
        return team + [ArenaPartyMember(name: look?.name ?? arena.playerName ?? "", portraitID: look?.portraitID ?? table.portraitID,
                                        classID: look?.classID ?? table.classID,
                                        hp: me.hp, maxHp: me.maxHp, powerMilli: me.powerMilli, maxPower: maxPower, isMe: true,
                                        chips: chips, watched: look != nil)]
    }
}

private extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}

/// Class (Warrior/Mage) and placeholder portrait choice, shared by Raid and Arena.
struct ClassPortraitPicker: View {
    @Bindable var table: TableClient

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("CLASS").font(.px(.caption)).foregroundStyle(Palette.muted)
            HStack(spacing: 8) {
                ForEach(table.catalog?.classes ?? []) { cls in
                    ChoiceButton(selected: table.classID == cls.id, color: cls.powerColor) {
                        table.classID = cls.id
                    } label: {
                        VStack(spacing: 2) {
                            Image(systemName: ClassIcon.symbol(cls.id)).font(.px(.title2))
                            Text(cls.name).font(.px(.callout, .bold)).lineLimit(1).minimumScaleFactor(0.8)
                            Text(cls.role).font(.px(.caption2))
                        }
                    }
                }
            }
            Text("PORTRAIT · \(Portraits.name(table.portraitID))").font(.px(.caption)).foregroundStyle(Palette.muted)
            ScrollViewReader { proxy in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(Portraits.ids, id: \.self) { id in
                            Button { table.portraitID = id } label: {
                                PortraitBadge(id: id, size: 64)
                                    .overlay(Circle().stroke(table.portraitID == id ? Palette.gold : .clear, lineWidth: 4))
                                    .padding(3)
                            }
                            .buttonStyle(.plain)
                            .id(id)
                            .accessibilityAddTraits(table.portraitID == id ? .isSelected : [])
                        }
                    }
                }
                .onAppear { proxy.scrollTo(table.portraitID, anchor: .center) }
            }
        }
    }
}

struct ChoiceButton<Label: View>: View {
    let selected: Bool
    let color: Color
    let action: () -> Void
    @ViewBuilder let label: () -> Label

    var body: some View {
        Button(action: action) {
            label()
                .frame(maxWidth: .infinity, minHeight: 60)
                .foregroundStyle(selected ? Palette.background : Palette.text)
                .background(selected ? color : Palette.panel, in: RoundedRectangle(cornerRadius: 10))
                .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(0.7), lineWidth: 2))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

enum ClassIcon {
    static func symbol(_ id: String) -> String {
        switch id {
        case "mage": return "wand.and.stars"
        case "cleric": return "sun.max.fill"
        case "rogue": return "eye.slash.fill"
        default: return "shield.lefthalf.filled"
        }
    }
}
