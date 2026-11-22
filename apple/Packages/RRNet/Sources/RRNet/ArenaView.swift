import SwiftUI

/// Phase 5 Arena screen: lobby (create / join an open match), countdown, the duel, the result.
struct ArenaView<Shelf: View>: View {
    let arena: ArenaClient
    @Bindable var table: TableClient   // class + portrait choice (from the selected hero)
    let size: CGSize
    let layout: PlayerLayout
    /// A hero is selected (you can't create or join a match without one).
    let hasHero: Bool
    /// For the prize code card on the result (the synced records).
    var status: DittoStatus?
    /// The "YOUR HEROES" shelf from PlayerView.
    @ViewBuilder let shelf: () -> Shelf
    @State private var selected: UInt32?
    @State private var dragging: UInt32?
    @State private var dragOffset: CGSize = .zero
    /// The opponent card on screen (global): a card dropped on it is cast.
    @State private var opponentFrame: CGRect = .zero

    var body: some View {
        phaseView
            // A fold or rotation mid-drag rebuilds the hand without an `onEnded`: reset the drag.
            .onChange(of: layout) {
                guard dragging != nil else { return }
                dragging = nil
                dragOffset = .zero
                arena.endAim()
            }
    }

    @ViewBuilder
    private var phaseView: some View {
        switch arena.phase {
        case .lobby:
            // Scrolls when the screen is short (closed foldable, phone in landscape).
            ScrollView { lobby.padding(.bottom, 12) }.scrollBounceBehavior(.basedOnSize)
        case .waiting(let id):
            waitingCard("Match \(id)", "Waiting for an opponent to join…")
        case .connecting:
            waitingCard("Opponent: \(arena.opponent?.name ?? "…")", "Connecting peer to peer… (no host)")
        case .countdown(let until):
            TimelineView(.periodic(from: .now, by: 0.1)) { context in
                VStack(spacing: 8) {
                    opponentCard(context.date)
                    Text("\(max(1, Int(until.timeIntervalSince(context.date).rounded(.up))))")
                        .font(.px(size: 96, .heavy)).foregroundStyle(Palette.gold)
                        .frame(maxWidth: .infinity)
                }
            }
        case .live: duel
        case .finished(let outcome): result(outcome)
        }
    }

    // MARK: Lobby

    private var lobby: some View {
        VStack(alignment: .leading, spacing: 12) {
            shelf()
            PixelButton("CREATE A 1V1 MATCH", icon: "plus") {
                arena.create(classID: table.classID, portraitID: table.portraitID)
            }
            .disabled(arena.catalogCards == nil || !hasHero)
            Text("OPEN MATCHES NEARBY").font(.px(.caption)).foregroundStyle(Palette.muted)
            if arena.openMatches.isEmpty {
                Text("None yet. Create one, or wait for someone nearby to.").font(.px(.callout)).foregroundStyle(Palette.muted)
            }
            ForEach(arena.openMatches) { match in
                Button {
                    if hasHero { arena.join(match, classID: table.classID, portraitID: table.portraitID) }
                } label: {
                    HStack {
                        PortraitBadge(id: match.creatorPortrait, size: 36)
                        VStack(alignment: .leading) {
                            Text(match.creatorName).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                            Text("\(match.creatorClass.capitalized) · match \(match.matchID)").font(.px(.caption)).foregroundStyle(Palette.muted)
                        }
                        Spacer()
                        Text("Join").font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                    }
                    .padding(10)
                    .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
            }
            if let error = arena.error { Text(error).foregroundStyle(Palette.warn).font(.px(.caption)) }
        }
    }

    private func waitingCard(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.px(.title3, .bold)).foregroundStyle(Palette.gold)
            HStack { ProgressView(); Text(detail).foregroundStyle(Palette.text) }
            Button("Cancel", role: .cancel) { arena.leave() }.buttonStyle(.bordered)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 12))
    }

    // MARK: Duel

    /// One column on a phone. When wide, the opponent with your hand under it on the left (drag a
    /// card up at them, as on a phone), and you (panel, last hit and cast) on the right.
    private var duel: some View {
        TimelineView(.periodic(from: .now, by: 0.1)) { context in
            if layout.wide {
                HStack(alignment: .top, spacing: 16) {
                    VStack(alignment: .leading, spacing: 10) {
                        target(context.date)
                        Spacer(minLength: 0)
                        hintText
                        hand(context.date)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                    .zIndex(1) // a dragged card passes over the right column, not under
                    ScrollView {
                        VStack(alignment: .leading, spacing: 10) {
                            if let me = arena.me { myPanel(me) }
                            feedback
                        }
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .frame(width: layout.sideWidth(size))
                }
            } else {
                VStack(alignment: .leading, spacing: 10) {
                    target(context.date)
                    feedback
                    if let me = arena.me { myPanel(me) }
                    hintText
                    hand(context.date)
                }
            }
        }
    }

    /// The opponent card as the target: tap it to cast the selected card; drop a card on it.
    private func target(_ now: Date) -> some View {
        opponentCard(now)
            .onTapGesture {
                if let id = selected, let card = arena.catalogCards?.card(id) { arena.cast(card); selected = nil }
            }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { opponentFrame = $0 }
            .accessibilityAddTraits(.isButton)
            .accessibilityHint(selected != nil ? "Casts the selected card" : "Select a card first")
    }

    @ViewBuilder
    private var feedback: some View {
        if let hit = arena.lastHitTaken {
            Text(hit.text).font(.px(.callout, .bold)).foregroundStyle(Palette.warn).id(hit.id)
        }
        if let r = arena.lastResult {
            Text(r.text).font(r.combo ? .px(.title3, .bold) : .px(.callout, .bold)).foregroundStyle(r.good ? Palette.gold : Palette.warn)
        }
    }

    private var hintText: some View {
        Text(selected == nil ? "Drag a card up at your opponent · or tap a card, then them" : "Now tap your opponent")
            .font(.px(.caption)).foregroundStyle(Palette.muted)
    }

    private func opponentCard(_ now: Date) -> some View {
        let o = arena.opponent
        let incoming = arena.incomingWarning
        return VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .top) {
                ZStack {
                    if let glow = o?.glow {
                        Circle().stroke(glow.color, lineWidth: 5).frame(width: 66, height: 66)
                            .shadow(color: glow.color, radius: 8)
                    }
                    PortraitBadge(id: o?.portraitID ?? 1, size: 54)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(o?.name ?? "Opponent").font(.px(.headline)).foregroundStyle(Palette.text).lineLimit(1)
                    Text((o?.classID ?? "").capitalized + (o?.shielded == true ? " · SHIELDED" : "")).font(.px(.caption))
                        .foregroundStyle(o?.shielded == true ? RaidElement.holy.color : Palette.muted)
                    if let glow = o?.glow {
                        Label("WEAK: \(glow.label.uppercased()) ×3", systemImage: glow.symbol).font(.px(.caption, .bold)).foregroundStyle(glow.color)
                    } else {
                        Text(o?.knockedOut == true ? "KNOCKED OUT" : "no weakness showing").font(.px(.caption)).foregroundStyle(Palette.muted)
                    }
                }
                Spacer()
                if arena.phase == .live {
                    Text(String(format: "%d:%02d", arena.secondsLeft / 60, arena.secondsLeft % 60))
                        .font(.px(.title3, .bold)).foregroundStyle(Palette.text)
                }
            }
            HPBar(hp: o?.hp ?? 0, maxHp: o?.maxHp ?? 1, color: Color(red: 0.85, green: 0.25, blue: 0.25))
            if let incoming {
                Label("INCOMING! \(incoming.name)", systemImage: incoming.element?.symbol ?? "star")
                    .font(.px(.headline, .bold)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 10).padding(.vertical, 4)
                    .background(incoming.element?.color ?? Palette.gold, in: Capsule())
                    .accessibilityLabel("Incoming \(incoming.name), \(incoming.element?.label ?? "no element")")
            }
        }
        .padding(12)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected != nil ? Palette.gold : (incoming?.element?.color ?? Palette.muted.opacity(0.5)), lineWidth: selected != nil || incoming != nil ? 3 : 1))
    }

    private func myPanel(_ me: ArenaHeroSnapshot) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                PortraitBadge(id: table.portraitID, size: 28)
                Text("YOU · \(table.classID.capitalized)").font(.px(.caption, .bold)).foregroundStyle(Palette.text)
                Spacer()
                if me.glowing {
                    Label("you're weak to \(me.weakness.label) now", systemImage: me.weakness.symbol)
                        .font(.px(.caption, .bold)).foregroundStyle(me.weakness.color)
                }
            }
            HPBar(hp: me.hp, maxHp: me.maxHp, color: Palette.ok)
            let tags = [me.shielded ? "SHIELD UP" : nil, me.reflecting ? "TAUNT: reflecting" : nil,
                        me.poisoned ? "POISONED" : nil, me.marked ? "MARKED" : nil].compactMap { $0 }
            if !tags.isEmpty {
                Text(tags.joined(separator: " · ")).font(.px(.caption2, .bold))
                    .foregroundStyle(me.poisoned || me.marked ? Palette.warn : RaidElement.holy.color)
            }
            PowerBarView(value: Double(me.powerMilli) / 1000, max: arena.catalogCards?.powerMax ?? 10,
                         name: arena.catalogCards?.heroClass(table.classID)?.powerName ?? "Power",
                         color: arena.catalogCards?.heroClass(table.classID)?.powerColor ?? .orange)
        }
    }

    private func hand(_ now: Date) -> some View {
        let me = arena.me
        let power = Double(me?.powerMilli ?? 0) / 1000
        let glow = arena.opponent?.glow
        let cards = ForEach(me?.hand ?? [], id: \.self) { id in
                if let card = arena.catalogCards?.card(id) {
                    PlayingCard(card: card, affordable: Double(card.cost) <= power + 0.001, lifted: selected == id || dragging == id,
                             glowMatch: card.element != nil && glow == card.element, comboHint: false,
                             minHeight: layout.cardMinHeight, maxHeight: layout.cardMaxHeight, arena: true)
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
        return HStack(spacing: 8) { cards }
    }

    private func result(_ outcome: ArenaOutcome) -> some View {
        ScrollView {
        VStack(spacing: 12) {
            Text(outcome == .win ? "VICTORY" : outcome == .lose ? "DEFEAT" : "DRAW")
                .font(.px(size: layout.tight ? 36 : 48, .heavy))
                .foregroundStyle(outcome == .win ? Palette.gold : outcome == .lose ? Palette.warn : Palette.text)
            if let me = arena.me, let o = arena.opponent {
                Text("You \(NumberText.grouped(me.hp))/\(NumberText.grouped(me.maxHp)) HP · \(o.name) \(NumberText.grouped(o.hp))/\(NumberText.grouped(o.maxHp)) HP").foregroundStyle(Palette.text)
            }
            if let claim = arena.lastClaim, let status { ClaimCodeCard(claim: claim, status: status, compact: layout.tight) }
            Button("Back to the lobby") { arena.leave() }.buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity)
        .padding(.top, layout.tight ? 12 : 40)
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

struct HPBar: View {
    let hp: Int
    let maxHp: Int
    let color: Color
    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 3).fill(Color.black.opacity(0.5))
                    RoundedRectangle(cornerRadius: 3).fill(color)
                        .frame(width: geo.size.width * CGFloat(max(0, hp)) / CGFloat(max(1, maxHp)))
                }
            }
            .frame(height: 10)
            .animation(.easeOut(duration: 0.2), value: hp)
            Text("\(NumberText.grouped(hp)) / \(NumberText.grouped(maxHp)) HP").font(.px(.caption2)).foregroundStyle(Palette.muted)
        }
        .accessibilityElement()
        .accessibilityLabel("\(NumberText.grouped(hp)) of \(NumberText.grouped(maxHp)) HP")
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
