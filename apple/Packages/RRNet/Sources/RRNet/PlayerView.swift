import SwiftUI

/// Phase 4 player screen: join with the host's code (class + portrait), then cast cards at the
/// monster: drag a card up (or flick it), or tap a card and then the monster.
public struct PlayerView: View {
    @Bindable private var client: TableClient
    private let arena: ArenaClient
    private let roster: CharacterRoster
    private let status: DittoStatus
    /// For the mesh graph (Ditto instance) and the player's place in presence metadata.
    private let bootstrap: DittoBootstrap?
    /// The spellbook: nil = closed; `.new` or an existing hero to edit.
    @State private var book: BookPage?
    @State private var showNetworkSheet = false
    @State private var showMesh = ProcessInfo.processInfo.environment["RR_MESH"] == "1" // test runs: open the mesh graph at launch

    enum BookPage: Identifiable {
        case new
        case edit(HeroCharacter)
        var id: String { if case .edit(let h) = self { return h.id } else { return "new" } }
        var hero: HeroCharacter? { if case .edit(let h) = self { return h } else { return nil } }
    }
    @AppStorage("playMode") private var mode = ProcessInfo.processInfo.environment["RR_ARENA"] != nil ? "arena" : "raid"
    @State private var selected: UInt32?
    @State private var dragging: UInt32?
    @State private var dragOffset: CGSize = .zero
    @State private var reviveHint = false

    public init(client: TableClient, arena: ArenaClient, roster: CharacterRoster, status: DittoStatus, bootstrap: DittoBootstrap? = nil) {
        self.client = client
        self.arena = arena
        self.roster = roster
        self.status = status
        self.bootstrap = bootstrap
    }

    private var heroShelf: some View {
        HeroShelf(roster: roster, catalog: client.catalog, onCreate: { book = .new }, onEdit: { book = .edit($0) })
    }

    public var body: some View {
        GeometryReader { geo in
            VStack(alignment: .leading, spacing: 10) {
                header
                if mode == "arena" {
                    ArenaView(arena: arena, table: client, size: geo.size, hasHero: roster.selected != nil) { heroShelf }
                } else if connected, client.raid?.monsterWireID != nil || client.roomIndex != nil {
                    battle(size: geo.size)
                } else if connected, case .connected = client.phase {
                    LobbyView(client: client, host: hostPeer) { client.leave() }
                } else {
                    joinPanel
                }
                Spacer(minLength: 0)
            }
            .padding(16)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .background(Palette.background)
        .font(.px(.body)) // default for text without its own font
        .sheet(isPresented: $showNetworkSheet) {
            NetworkSheet(client: client, status: status, peer: networkPeer.peer, peerRole: networkPeer.role) { showNetworkSheet = false }
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
                .presentationBackground(Palette.background)
        }
        .onChange(of: presencePlace, initial: true) { _, place in bootstrap?.setPlace(place) }
        #if os(iOS)
        .fullScreenCover(isPresented: $showMesh) {
            MeshGraphView(ditto: bootstrap?.ditto) { showMesh = false }
        }
        #else
        .sheet(isPresented: $showMesh) {
            MeshGraphView(ditto: bootstrap?.ditto) { showMesh = false }
                .frame(minWidth: 900, idealWidth: 1100, minHeight: 680, idealHeight: 820)
        }
        #endif
        #if os(iOS)
        .fullScreenCover(item: $book) { page in
            SpellbookView(roster: roster, catalog: client.catalog, editing: page.hero) { book = nil }
        }
        #else
        .sheet(item: $book) { page in
            SpellbookView(roster: roster, catalog: client.catalog, editing: page.hero) { book = nil }
                .frame(minWidth: 420, minHeight: 700)
        }
        #endif
    }

    // MARK: Pieces

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
        HStack {
            Text("RUNE RAID").font(.px(.headline)).foregroundStyle(Palette.gold)
            Spacer()
            if mode == "arena", let o = arena.opponent, let peer = arena.hub?.state.peers.first(where: { $0.peerKey == o.peerKey }) {
                Text(peer.rttMs.map { "\($0) ms" } ?? "—").font(.px(.caption)).foregroundStyle(Palette.muted)
            } else if let peer = hostPeer, inRoom {
                // In a room only: the lobby's connection panel already shows the ping.
                Text(peer.rttMs.map { "\($0) ms" } ?? "—").font(.px(.caption)).foregroundStyle(Palette.muted)
            }
            if inLobby {
                PixelButton("LEAVE", compact: true, tint: Color(red: 1, green: 0.45, blue: 0.4)) { client.leave() }
                    .accessibilityLabel("Leave the lobby")
            }
            MeshGraphButton { showMesh = true }
            CogButton { showNetworkSheet = true }
        }
        if presencePlace == .menu {
            // Tells devices apart in the mesh graph until a hero joins a lobby.
            Text("THIS DEVICE · #\(DeviceCode.current)").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
                .accessibilityLabel("This device's code: \(DeviceCode.current.map(String.init).joined(separator: " "))")
        }
        if arena.phase == .lobby && !(connected && mode == "raid") {
            ModeSwitch(mode: $mode)
        }
        }
    }

    private var joinPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                TextField("CODE", text: $client.code)
                    .font(.px(size: 32, .heavy))
                    .foregroundStyle(Palette.gold)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.characters)
                    #endif
                    .onSubmit { client.join() }
                PixelButton("JOIN", compact: true) { client.join() }
                    .disabled(client.code.count != 4 || !status.started || roster.selected == nil)
            }
            Text(phaseText).foregroundStyle(connected ? Palette.ok : Palette.text).font(.px(.callout))
            if let error = client.error ?? status.error {
                Text(error).foregroundStyle(Palette.warn).font(.px(.callout))
            }
            heroShelf
            if connected { Text("Waiting for the host to start the room…").foregroundStyle(Palette.muted).font(.px(.callout)) }
        }
    }

    @ViewBuilder
    private func battle(size: CGSize) -> some View {
        let raid = client.raid ?? PlayerRaidView()
        let catalog = client.catalog
        let selectedCard = selected.flatMap { catalog?.card($0) }
        let myClass = catalog?.heroClass(client.classID)

        HStack(spacing: 8) {
            Text("ROOM \((client.roomIndex ?? 0) + 1)\(client.roomKind == .normal ? "" : " · " + client.roomKind.rawValue.uppercased())")
                .font(.px(.caption, .bold)).foregroundStyle(client.roomKind == .elite ? Palette.warn : Palette.muted)
            Spacer()
            Text("SCORE \(raid.score)").font(.px(.caption, .bold)).foregroundStyle(Palette.gold)
        }

        MonsterList(raid: raid, catalog: catalog, isWarrior: client.classID == "warrior",
                    armed: selectedCard?.isAttack == true && selectedCard?.targetsAll == false) { index in
            if let card = selectedCard, card.isAttack { client.cast(card, monster: index); selected = nil }
        }

        PartyStrip(heroes: raid.heroes, mySlot: client.mySlot,
                   armed: selectedCard.map { !$0.isAttack && $0.target != .self } ?? false) { slot in
            guard let card = selectedCard, !card.isAttack else { return }
            client.cast(card, heroSlot: slot == client.mySlot ? nil : slot)
            selected = nil
        }

        ForEach(raid.loot, id: \.lootID) { loot in
            Button { client.claimLoot(loot.lootID) } label: {
                Label("GRAB \((catalog?.lootNames[loot.itemID] ?? "POTION").uppercased())", systemImage: "flask.fill")
                    .font(.px(.headline)).frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent).tint(Palette.gold)
        }

        if let result = client.lastResult {
            Text(result.text)
                .font(result.combo ? .px(.title3, .bold) : .px(.callout, .bold))
                .foregroundStyle(result.combo ? RaidElement.ice.color : (result.good ? Palette.gold : Palette.warn))
                .id(result.id)
                .transition(.opacity)
        }
        if let hurt = client.lastHurt {
            Text(hurt.text).font(.px(.callout, .bold))
                .foregroundStyle(hurt.protected ? RaidElement.holy.color : Palette.warn)
                .id("hurt\(hurt.id)")
        }

        if let me = client.me {
            HPBarView(hp: me.hp, maxHp: me.maxHp, downMs: me.downMs)
        }
        TimelineView(.periodic(from: .now, by: 0.1)) { context in
            PowerBarView(value: client.predictedPower(at: context.date), max: catalog?.powerMax ?? 10,
                         name: myClass?.powerName ?? "Power", color: myClass?.powerColor ?? .orange)
        }

        HStack {
            Text(hint(for: selectedCard)).font(.px(.caption)).foregroundStyle(Palette.muted)
            Spacer()
            if let card = selectedCard, card.target == .self || card.target == .allyOrSelf {
                Button("Cast on me") { client.cast(card); selected = nil }.font(.px(.caption, .bold))
            }
        }

        HStack(spacing: 8) {
            ForEach(raid.hand, id: \.self) { id in
                if let card = catalog?.card(id) {
                    TimelineView(.periodic(from: .now, by: 0.25)) { context in
                        CardView(card: card, affordable: Double(card.cost) <= client.predictedPower(at: context.date) + 0.001,
                                 lifted: selected == id,
                                 glowMatch: card.element != nil && raid.monsters.contains { $0.alive && $0.glow == card.element },
                                 comboHint: raid.frozen && card.element == .physical && card.isAttack)
                    }
                    .offset(dragging == id ? dragOffset : .zero)
                    .zIndex(dragging == id ? 1 : 0)
                    .onTapGesture {
                        if card.name == "Revive", !client.teammates.contains(where: \.down) {
                            reviveHint = true
                            selected = nil
                        } else {
                            reviveHint = false
                            selected = selected == id ? nil : id
                        }
                    }
                    .gesture(
                        DragGesture(minimumDistance: 8, coordinateSpace: .global)
                            .onChanged { value in
                                dragging = id
                                dragOffset = value.translation
                                client.aim(x: value.location.x / max(size.width, 1), y: value.location.y / max(size.height, 1), card: id)
                            }
                            .onEnded { value in
                                // Drag up past the line, or flick up.
                                if value.translation.height < -90 || value.predictedEndTranslation.height < -260 {
                                    release(card, atX: value.location.x / max(size.width, 1), raid: raid)
                                }
                                client.endAim()
                                withAnimation(.spring(duration: 0.2)) { dragOffset = .zero; dragging = nil }
                            }
                    )
                    .accessibilityElement(children: .combine)
                    .accessibilityAction(named: "Cast") { release(card, atX: 0.5, raid: raid) }
                }
            }
        }
        .animation(.easeOut(duration: 0.2), value: raid.hand)
        .disabled(client.me?.down == true)
        .opacity(client.me?.down == true ? 0.4 : 1)
        .overlay {
            if let pending = client.pendingCatch {
                CatchOverlay(pending: pending, from: "P\(pending.fromSlot + 1)") { success, accuracy in
                    client.answerCatch(success: success, accuracy: accuracy)
                }
            }
        }
    }

    /// A card dragged up: attacks go to the monster under the finger; teammate cards need a pick
    /// unless there's only one teammate; self cards just go.
    private func release(_ card: RaidCard, atX x: Double, raid: PlayerRaidView) {
        if card.isAttack {
            let living = raid.monsters.filter(\.alive)
            let index = living.isEmpty ? nil : living[min(living.count - 1, max(0, Int(x * Double(living.count))))].index
            client.cast(card, monster: card.targetsAll ? nil : index)
        } else if card.target == .ally {
            let mates = client.teammates.filter { card.name == "Revive" ? $0.down : !$0.down }
            if mates.count == 1 { client.cast(card, heroSlot: mates[0].slot) } else { selected = card.wireID }
        } else {
            client.cast(card)
        }
    }

    private func hint(for card: RaidCard?) -> String {
        if reviveHint, card == nil { return "Revive: nobody is knocked down right now" }
        guard let card else { return "Drag a card up to cast · or tap a card, then its target" }
        return "\(card.name): tap \(card.targetHint)"
    }

    // MARK: State

    /// The link the network sheet shows: the Arena opponent, else the Raid host.
    private var networkPeer: (peer: HubPeer?, role: String) {
        if mode == "arena", let o = arena.opponent, let peer = arena.hub?.state.peers.first(where: { $0.peerKey == o.peerKey }) {
            return (peer, "Opponent")
        }
        return (hostPeer, "Host")
    }

    /// Where this player is, for presence metadata (`at`): the mesh graph shows heroes in a
    /// lobby or game, and device codes elsewhere.
    private var presencePlace: PresencePlace {
        if mode == "arena" {
            if case .lobby = arena.phase { return .menu }
            return .arena
        }
        if inRoom { return .raid }
        if inLobby { return .lobby }
        return .menu
    }

    /// Joined a Raid table, waiting for the host to start.
    private var inLobby: Bool {
        guard mode == "raid", connected, !inRoom, case .connected = client.phase else { return false }
        return true
    }

    /// Playing a room (past the lobby).
    private var inRoom: Bool { connected && (client.raid?.monsterWireID != nil || client.roomIndex != nil) }

    private var hostPeer: HubPeer? {
        guard let key = client.hostPeerKey else { return nil }
        return client.hub?.state.peers.first { $0.peerKey == key }
    }

    private var connected: Bool { hostPeer?.openTopics.contains(.ctrl) == true }

    private var phaseText: String {
        switch client.phase {
        case .idle: return status.started ? "Enter the code on the host screen." : "Starting Ditto…"
        case .lookingUp(let code): return "Looking for table \(code)…"
        case .connecting:
            return connected ? "Connected, waiting for Welcome…" : "Found the host, connecting…"
        case .connected(let slot):
            guard connected, let peer = hostPeer else { return "Reconnecting…" }
            return "Player \(slot + 1) · \(peer.rttMs.map { "\($0) ms" } ?? "—") · \(LinkNames.describe(peer.transports))"
        }
    }
}

/// The room's monsters as tiles with their art, HP, glowing weakness and status. Tap one to aim the
/// selected card at it.
struct MonsterList: View {
    let raid: PlayerRaidView
    let catalog: RaidCatalog?
    let isWarrior: Bool
    let armed: Bool
    let onTap: (Int) -> Void

    var body: some View {
        VStack(spacing: 6) {
            HStack(alignment: .top, spacing: 8) {
                ForEach(raid.monsters) { m in
                    MonsterTile(monster: m, name: catalog?.monsterNames[m.wireID] ?? "—", isWarrior: isWarrior,
                                armed: armed && m.alive, large: raid.monsters.count == 1)
                        .onTapGesture { if m.alive { onTap(m.index) } }
                        .accessibilityAddTraits(.isButton)
                        .accessibilityHint(armed ? "Casts the selected card at it" : "Select a card first")
                }
            }
            if raid.cleared {
                Text("ROOM CLEARED").font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
            }
        }
    }
}

struct MonsterTile: View {
    let monster: PlayerMonster
    let name: String
    let isWarrior: Bool
    let armed: Bool
    let large: Bool

    private var accent: Color { monster.glow?.color ?? Palette.muted }

    var body: some View {
        VStack(spacing: 4) {
            ZStack {
                if let glow = monster.glow, monster.alive {
                    Circle().fill(glow.color.opacity(0.35)).blur(radius: 18).padding(10)
                }
                if let cg = MonsterArt.cgImage(wireID: monster.wireID) {
                    Image(decorative: cg, scale: 1)
                        .resizable()
                        .interpolation(.none)
                        .scaledToFit()
                        .colorMultiply(monster.frozen ? Color(red: 0.65, green: 0.88, blue: 1) : .white)
                        .shadow(color: monster.glow?.color ?? .clear, radius: monster.alive ? 6 : 0)
                } else {
                    RoundedRectangle(cornerRadius: 8).fill(Color.gray.opacity(0.4)).padding(14)
                }
            }
            .frame(height: large ? 170 : 104)
            .opacity(monster.alive ? 1 : 0.3)
            .grayscale(monster.alive ? 0 : 1)

            Text(name.uppercased()).font(.px(.caption2, .bold)).foregroundStyle(monster.alive ? Palette.text : Palette.muted)
                .lineLimit(1).minimumScaleFactor(0.7)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.black.opacity(0.5))
                    Capsule().fill(Color(red: 0.85, green: 0.25, blue: 0.25))
                        .frame(width: geo.size.width * CGFloat(monster.hpPercent) / 100)
                }
            }
            .frame(height: 6)
            .animation(.easeOut(duration: 0.2), value: monster.hpPercent)
            if !monster.alive {
                Text("DEFEATED").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
            } else if let glow = monster.glow {
                Label("WEAK: \(glow.label.uppercased())", systemImage: glow.symbol)
                    .font(.px(.caption2, .bold)).foregroundStyle(glow.color).lineLimit(1).minimumScaleFactor(0.7)
            } else {
                Text("no weakness showing").font(.px(.caption2)).foregroundStyle(Palette.muted).lineLimit(1).minimumScaleFactor(0.7)
            }
            let tags = [monster.frozen ? (isWarrior ? "FROZEN · SHATTER IT" : "FROZEN") : nil,
                        monster.poisoned ? "POISON · FIRE = FLARE" : nil,
                        monster.marked ? "MARKED +50%" : nil].compactMap { $0 }
            if monster.alive, !tags.isEmpty {
                Text(tags.joined(separator: " · ")).font(.px(.caption2, .bold))
                    .foregroundStyle(monster.frozen ? RaidElement.ice.color : (monster.marked ? RaidElement.holy.color : RaidElement.poison.color))
                    .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.7)
            }
        }
        .padding(8)
        .frame(maxWidth: .infinity)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : accent.opacity(0.6), lineWidth: armed ? 3 : 1.5))
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(name), \(monster.hpPercent) percent\(monster.glow.map { ", weak to \($0.label)" } ?? "")")
    }
}

/// Teammates (and you) as small character sheets in the PixelLab frame: portrait, name, class, HP,
/// and status. Tap one to play the selected support card on them.
struct PartyStrip: View {
    let heroes: [PlayerHero]
    let mySlot: Int?
    let armed: Bool
    let onTap: (Int) -> Void

    var body: some View {
        HStack(spacing: 6) {
            ForEach(heroes) { h in
                HeroCard(hero: h, isMe: h.slot == mySlot, armed: armed)
                    .onTapGesture { onTap(h.slot) }
            }
        }
    }
}

struct HeroCard: View {
    let hero: PlayerHero
    let isMe: Bool
    let armed: Bool

    var body: some View {
        let slotColor = Palette.slots[hero.slot % Palette.slots.count]
        VStack(spacing: 3) {
            ZStack(alignment: .bottomTrailing) {
                PortraitBadge(id: hero.portraitID, size: 46)
                    .grayscale(hero.down ? 1 : 0)
                if hero.shielded {
                    Image(systemName: "shield.fill").font(.px(.caption2)).foregroundStyle(RaidElement.holy.color)
                        .padding(3).background(Palette.background.opacity(0.85), in: Circle())
                }
            }
            Text(isMe ? "YOU" : "P\(hero.slot + 1)").font(.px(.caption2, .bold)).foregroundStyle(slotColor)
            Text(hero.classID.capitalized).font(.px(size: 9, .semibold)).foregroundStyle(Palette.muted)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(Color.black.opacity(0.6))
                    Capsule().fill(hero.hpFraction < 0.3 ? Palette.warn : Palette.ok).frame(width: geo.size.width * hero.hpFraction)
                }
            }
            .frame(height: 5)
            Text(hero.down ? "DOWN \(Int((Double(hero.downMs) / 1000).rounded(.up)))s" : "\(hero.hp)/\(hero.maxHp)")
                .font(.px(size: 9, .bold))
                .foregroundStyle(hero.down ? Palette.warn : Palette.text)
            HStack(spacing: 3) {
                if hero.guarded { Image(systemName: "person.2.fill").foregroundStyle(.orange) }
                if hero.taunting { Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Palette.warn) }
            }
            .font(.px(size: 9))
            .frame(height: 10)
        }
        // Clear of the frame's border (42 / 51 / 47 image px at 0.5 pt per pixel).
        .padding(.horizontal, 26)
        .padding(.top, 22)
        .padding(.bottom, 26)
        .frame(maxWidth: .infinity)
        .background(FramePanel("hero_card_frame"))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : .clear, lineWidth: 3).shadow(color: Palette.gold, radius: armed ? 6 : 0))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(isMe ? "You" : "Player \(hero.slot + 1)"), \(hero.classID), \(hero.down ? "knocked down" : "\(hero.hp) of \(hero.maxHp) HP")")
        .accessibilityAddTraits(.isButton)
    }
}

struct HPBarView: View {
    let hp: Int
    let maxHp: Int
    let downMs: Int

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(downMs > 0 ? "KNOCKED DOWN · BACK IN \(Int((Double(downMs) / 1000).rounded(.up))) S" : "HP")
                    .font(.px(.caption, .bold)).foregroundStyle(downMs > 0 ? Palette.warn : Palette.muted)
                Spacer()
                Text("\(hp) / \(maxHp)").font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Rectangle().fill(Color.black.opacity(0.5))
                    Rectangle().fill(Double(hp) / Double(max(1, maxHp)) < 0.3 ? Palette.warn : Palette.ok)
                        .frame(width: geo.size.width * CGFloat(hp) / CGFloat(max(1, maxHp)))
                }
            }
            .frame(height: 10)
            .animation(.easeOut(duration: 0.2), value: hp)
        }
        .accessibilityElement()
        .accessibilityLabel(downMs > 0 ? "Knocked down" : "HP \(hp) of \(maxHp)")
    }
}

/// "Heal incoming": a timing bar with a sweet spot. Tap (or swipe up) while the marker is in the gold zone.
struct CatchOverlay: View {
    let pending: PendingCatch
    let from: String
    let answer: (Bool, Double) -> Void
    /// Where the marker is perfect, as a share of the window.
    static let sweet = 0.6

    var body: some View {
        TimelineView(.animation) { context in
            let progress = context.date.timeIntervalSince(pending.receivedAt) * 1000 / Double(max(1, pending.windowMs))
            VStack(spacing: 10) {
                Text("HEAL INCOMING FROM \(from)").font(.px(.headline)).foregroundStyle(Palette.ok)
                Image(systemName: "sparkles").font(.px(size: 44)).foregroundStyle(RaidElement.holy.color)
                    .scaleEffect(1 + 0.15 * sin(progress * 12))
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.black.opacity(0.6))
                        Capsule().fill(Palette.gold.opacity(0.7))
                            .frame(width: geo.size.width * 0.2).offset(x: geo.size.width * (Self.sweet - 0.1))
                        Rectangle().fill(.white).frame(width: 4).offset(x: geo.size.width * min(1, progress))
                    }
                }
                .frame(height: 14)
                Text("TAP OR SWIPE UP · MISS 15% · CATCH 30% · PERFECT 45%").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
            }
            .padding(16)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Palette.background.opacity(0.94), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
            .onTapGesture { resolve(progress) }
            .gesture(DragGesture(minimumDistance: 20).onEnded { v in if v.translation.height < -30 { resolve(progress) } })
            .onChange(of: progress >= 1) { _, done in if done { answer(false, 0) } }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { resolve(Self.sweet) }
        }
    }

    private func resolve(_ progress: Double) {
        guard progress < 1 else { answer(false, 0); return }
        answer(true, max(0, 1 - abs(progress - Self.sweet) / 0.5))
    }
}

struct PowerBarView: View {
    let value: Double
    let max: Int
    let name: String
    let color: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(name.uppercased()).font(.px(.caption)).foregroundStyle(Palette.muted)
                Spacer()
                Text("\(Int(value)) / \(max)").font(.px(.caption, .bold)).foregroundStyle(color)
            }
            HStack(spacing: 3) {
                ForEach(0..<max, id: \.self) { i in
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Rectangle().fill(Color.black.opacity(0.5))
                            Rectangle().fill(color).frame(width: geo.size.width * CGFloat(Swift.max(0, Swift.min(1, value - Double(i)))))
                        }
                    }
                    .frame(height: 12)
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel("\(name) \(Int(value)) of \(max)")
    }
}

struct CardView: View {
    let card: RaidCard
    let affordable: Bool
    let lifted: Bool
    let glowMatch: Bool
    let comboHint: Bool

    private var accent: Color { card.element?.color ?? Palette.gold }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("\(card.cost)").font(.px(.headline)).foregroundStyle(Palette.background)
                    .frame(width: 24, height: 24).background(Palette.gold, in: Circle())
                Spacer()
                Image(systemName: card.element?.symbol ?? (card.isAttack ? "star" : "plus.circle")).foregroundStyle(accent)
            }
            Text(card.name).font(.px(.caption, .bold)).foregroundStyle(Palette.text).lineLimit(2).minimumScaleFactor(0.8)
            Spacer(minLength: 0)
            Text(card.summary).font(.px(.caption2)).foregroundStyle(card.isAttack ? Palette.muted : accent)
                .lineLimit(3).minimumScaleFactor(0.75)
        }
        .padding(8)
        .frame(maxWidth: .infinity, minHeight: 120, maxHeight: 140, alignment: .topLeading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(
            lifted ? Palette.gold : (comboHint ? RaidElement.ice.color : (glowMatch ? accent : Palette.muted.opacity(0.4))),
            lineWidth: lifted || comboHint || glowMatch ? 3 : 1))
        .opacity(affordable ? 1 : 0.45)
        .offset(y: lifted ? -12 : 0)
        .accessibilityLabel("\(card.name), costs \(card.cost), \(card.summary)\(affordable ? "" : ", not enough power")")
    }
}

/// Raid / Arena switch: two pixel-art tiles. The selected one gets the gold hero-card frame; the
/// other stays readable on dark stone (light text, dimmed icon).
struct ModeSwitch: View {
    @Binding var mode: String

    var body: some View {
        HStack(spacing: 10) {
            tile("raid", title: "RAID", subtitle: "with a host", icon: "mode_raid")
            tile("arena", title: "ARENA", subtitle: "1v1 · no host", icon: "mode_arena")
        }
    }

    private func tile(_ id: String, title: String, subtitle: String, icon: String) -> some View {
        let selected = mode == id
        return Button { withAnimation(.easeOut(duration: 0.15)) { mode = id } } label: {
            HStack(spacing: 10) {
                Group {
                    if let cg = UIArt.icon(icon) {
                        Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                    } else {
                        Image(systemName: id == "raid" ? "door.left.hand.closed" : "figure.fencing").font(.px(.title))
                    }
                }
                .frame(width: 52, height: 52)
                .saturation(selected ? 1 : 0.35)
                .opacity(selected ? 1 : 0.75)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.px(size: 20, .heavy))
                        .foregroundStyle(selected ? Palette.gold : Palette.text)
                    Text(subtitle).font(.px(.caption, .semibold))
                        .foregroundStyle(selected ? Palette.text : Palette.muted)
                }
                Spacer(minLength: 0)
            }
            .padding(.leading, selected ? 22 : 14)
            .padding(.trailing, 10)
            .padding(.vertical, selected ? 20 : 12)
            .frame(maxWidth: .infinity, minHeight: 92)
            .background {
                if selected {
                    FramePanel("hero_card_frame")
                } else {
                    RoundedRectangle(cornerRadius: 10).fill(Palette.panel)
                        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.muted.opacity(0.35), lineWidth: 1.5))
                        .padding(6)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title.capitalized), \(subtitle)")
        .accessibilityAddTraits(selected ? [.isSelected, .isButton] : .isButton)
    }
}
