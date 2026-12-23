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
                // The duel is a SpriteKit scene (plan 2026-12-04 Task 9); it caps its own text (the fight's 1.3, the Message
                // card's 1.15), as the SwiftUI duel's `fightTextCap` did.
                DuelSceneView(model: arena, table: table, layout: layout, tablet: tablet)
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
        case "druid": return "leaf.fill"
        case "warlock": return "moon.fill"
        case "ranger": return "scope"
        case "monk": return "figure.martial.arts"
        default: return "shield.lefthalf.filled"
        }
    }
}
