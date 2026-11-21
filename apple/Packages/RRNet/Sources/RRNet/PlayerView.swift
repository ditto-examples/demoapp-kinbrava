import SwiftUI

/// How the player screens arrange themselves for the space they get. It goes by the window's size,
/// never the device, so it follows a foldable as it opens and closes, a phone as it rotates, and a
/// Mac window as it resizes. Android's twin is `PlayerLayout` in `MainActivity.kt`.
struct PlayerLayout: Equatable {
    /// Two columns: the battlefield on the left, your HP, power and hand on the right. Unfolded
    /// foldables, phones in landscape, iPads in landscape. A tall window (iPad or Duo in portrait)
    /// keeps the phone's single column.
    let wide: Bool
    /// Not much height for this arrangement: compact party cards and shorter hand cards so the
    /// hand always fits (closed foldables, small phones, phones in landscape).
    let tight: Bool

    init(_ size: CGSize) {
        wide = size.width >= 600 && size.width >= size.height * 0.85
        tight = size.height < (wide ? 520 : 720)
    }

    var cardMinHeight: CGFloat { tight ? 92 : 120 }
    var cardMaxHeight: CGFloat { tight ? 116 : 140 }
    /// The right-hand column in the wide layout: you and the party.
    func sideWidth(_ size: CGSize) -> CGFloat { min(380, size.width * 0.34) }
}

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
    /// System Configuration (the cog; also 5 taps on the title, and the BOT badge).
    @State private var showConfig = ProcessInfo.processInfo.environment["RR_CONFIG"] == "1" // test runs: open it at launch
    @State private var showMesh = ProcessInfo.processInfo.environment["RR_MESH"] == "1" // test runs: open the mesh graph at launch
    /// Event stats: MY CODES and the LEADERBOARD (System Configuration). `RR_STATS=codes|leaderboard` opens one at launch.
    @State private var showCodes = ProcessInfo.processInfo.environment["RR_STATS"] == "codes"
    @State private var showBoard = ProcessInfo.processInfo.environment["RR_STATS"] == "leaderboard"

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
    /// Where each monster tile and the monster row are on screen (global), so a card dropped on a
    /// monster hits that monster.
    @State private var monsterFrames: [Int: CGRect] = [:]
    /// Where each party card is (global, by slot): a support card dropped on one is played on them.
    @State private var heroFrames: [Int: CGRect] = [:]
    /// A belt potion picked (by slot in the belt): the next party card tapped gets it.
    @State private var selectedBeltSlot: Int?
    /// A belt potion being dragged (slot) and how far.
    @State private var draggingBelt: Int?
    @State private var beltOffset: CGSize = .zero
    /// Dead: the player chose to keep watching (no "You died" panel).
    @State private var watching = false
    @State private var monsterRow: CGRect = .zero
    // Bot mode: System Configuration's shortcut (5 taps on the title within 3 s), and where the hand cards, belt
    // potions, loot buttons and the catch bar are (global) so the bot's finger can act out its moves.
    @State private var titleTaps: [Date] = []
    @State private var cardFrames: [UInt32: CGRect] = [:]
    @State private var beltFrames: [UInt32: CGRect] = [:]
    @State private var lootFrames: [Int: CGRect] = [:]
    @State private var catchFrame: CGRect?
    @State private var interruptFrame: CGRect?
    @State private var continueFrame: CGRect?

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
            let layout = PlayerLayout(geo.size)
            VStack(alignment: .leading, spacing: 10) {
                header
                content(size: geo.size, layout: layout)
                    // Fills the rest of the screen, top aligned, so the flexible monster art and the
                    // join panel's scroll view get all the spare height (a Spacer here would split it).
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }
            .padding(16)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            // Folding, unfolding or rotating mid-drag rebuilds the hand and cancels the drag
            // without an `onEnded`: drop the lifted card and stop aiming.
            .onChange(of: layout) { cancelDrag() }
            .overlay { botFingerLayer }
        }
        .background(Palette.background)
        .font(.px(.body)) // default for text without its own font
        .sheet(isPresented: $showConfig) {
            PlayerConfigSheet(client: client, status: status, peer: networkPeer.peer, peerRole: networkPeer.role,
                              onStartBot: { startBot($0) },
                              onClearPlayers: { showConfig = false; clearPlayers() },
                              onOpenMesh: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showMesh = true } },
                              onOpenCodes: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showCodes = true } },
                              onOpenLeaderboard: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showBoard = true } },
                              onClose: { showConfig = false })
                .presentationDetents([.large])
                .presentationDragIndicator(.visible)
                .presentationBackground(Palette.background)
                #if os(macOS)
                .frame(minWidth: 460, idealWidth: 560, minHeight: 600, idealHeight: 760)
                #endif
        }
        .onChange(of: presencePlace, initial: true) { _, place in
            bootstrap?.setPlace(place)
            #if os(iOS)
            // At a table (lobby, raid, Arena) the screen stays on: you may watch for a while without
            // touching it (waiting for the host, watching after you fall). Menus sleep as usual.
            UIApplication.shared.isIdleTimerDisabled = place != .menu
            #endif
        }
        .meshGraphCover(isPresented: $showMesh, ditto: bootstrap?.ditto)
        .statsCover(isPresented: $showCodes) { MyCodesView(status: status, heroId: roster.selectedID) { showCodes = false } }
        .statsCover(isPresented: $showBoard) { LeaderboardView(status: status, event: client.eventName) { showBoard = false } }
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

    /// What fills the screen under the header: the Arena, the battle, the lobby or the join panel.
    @ViewBuilder
    private func content(size: CGSize, layout: PlayerLayout) -> some View {
        if mode == "arena" {
            ArenaView(arena: arena, table: client, size: size, layout: layout, hasHero: roster.selected != nil, status: status) { heroShelf }
        } else if connected, let results = client.results {
            if results.victory, let board = client.roomResults, board.lastRoom {
                // VICTORY: the boss room's results with the whole run's totals.
                roomResults(board, layout: layout) {
                    if let claim = client.lastRunClaim { ClaimCodeCard(claim: claim, status: status, compact: layout.tight) }
                    Text("Waiting for the host to start the next raid…").font(.px(.callout)).foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center)
                    PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true) { client.leave() }
                }
            } else {
                ScrollView {
                    ResultsPanel(results: results, claim: client.lastRunClaim, status: status, compact: layout.tight) { client.leave() }
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        } else if connected, inRoom, let board = client.roomResults {
            roomResults(board, layout: layout) { EmptyView() }
        } else if connected, client.raid?.monsterWireID != nil || client.roomIndex != nil {
            battle(size: size, layout: layout)
        } else if connected, case .connected = client.phase {
            LobbyView(client: client, host: hostPeer, wide: layout.wide) { client.leave() }
        } else {
            // Scrolls when the screen is short (closed foldable, phone in landscape).
            ScrollView {
                joinPanel.padding(.bottom, 12)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    /// The room results between rooms (and VICTORY after the boss): your row highlighted, your rank per column,
    /// CONTINUE (dead heroes too). Cards, potions, loot and Interrupt are gone until the next room; a heal catch
    /// already on its way can still be caught over the table.
    private func roomResults<Footer: View>(_ board: RoomResultsBoard, layout: PlayerLayout, @ViewBuilder footer: @escaping () -> Footer) -> some View {
        let offer: ContinueOffer = client.canContinue ? .live : (client.continueWaiting ? .waiting : .none)
        return ScrollView {
            RoomResultsPanel(board: board, mySlot: client.mySlot, compact: layout.tight, offer: offer,
                             onContinue: { client.continueRoom() }, onContinueFrame: { continueFrame = $0 }, footer: footer)
                .frame(maxWidth: 640)
                .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        .overlay(alignment: .bottom) {
            if let pending = client.pendingCatch {
                CatchOverlay(pending: pending, from: "P\(pending.fromSlot + 1)", hint: client.catalog?.healCatchText ?? "TAP OR SWIPE UP", compact: layout.tight) { success, accuracy in
                    client.answerCatch(success: success, accuracy: accuracy)
                }
                .frame(height: layout.tight ? 120 : 160)
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { catchFrame = $0 }
            }
        }
        .onAppear {
            // The room is over: drop a lifted card or picked potion.
            cancelDrag()
            selected = nil
            selectedBeltSlot = nil
        }
    }

    /// A drag that ended without `onEnded` (the hand was rebuilt): put the card back, stop aiming.
    private func cancelDrag() {
        guard dragging != nil else { return }
        dragging = nil
        dragOffset = .zero
        client.endAim()
    }

    // MARK: Pieces

    private var header: some View {
        VStack(alignment: .leading, spacing: 8) {
        HStack {
            Text("RUNE RAID").font(.px(.headline)).foregroundStyle(Palette.gold)
                .onTapGesture {
                    let now = Date()
                    titleTaps = (titleTaps + [now]).filter { now.timeIntervalSince($0) <= 3 }
                    if titleTaps.count >= 5 { titleTaps = []; showConfig = true }
                }
            if let bot = client.bot { BotBadge(level: bot.level) { showConfig = true } }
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
            CogButton { showConfig = true }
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

    /// One column on a phone in portrait (and on a closed foldable): the battlefield, then your side.
    /// When wide, two columns: the monsters with your hand right under them on the left (drag a card
    /// up to cast, as on a phone), and you and the party on the right (last cast and hit, HP, power,
    /// party, loot).
    @ViewBuilder
    private func battle(size: CGSize, layout: PlayerLayout) -> some View {
        let raid = client.raid ?? PlayerRaidView()
        let catalog = client.catalog
        let selectedCard = selected.flatMap { catalog?.card($0) }

        if layout.wide {
            HStack(alignment: .top, spacing: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    roomHeader(raid)
                    telegraphBanner(raid)
                    // Priority: the art grows first (up to square); the spacer takes what's left, so
                    // the hand sits at the bottom and the background shows between.
                    monsters(raid, catalog: catalog, selectedCard: selectedCard, layout: layout)
                        .layoutPriority(1)
                    Spacer(minLength: 0)
                    hintRow(selectedCard)
                    hand(raid, catalog: catalog, size: size, layout: layout)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .zIndex(1) // a card dragged to the party passes over it, not under
                // Scrolls if a short screen (phone in landscape) can't fit a full party and loot.
                ScrollView {
                    VStack(alignment: .leading, spacing: 10) {
                        feedback
                        vitals(catalog)
                        belt(raid, catalog: catalog)
                        party(raid, selectedCard: selectedCard, layout: layout)
                        loot(raid, catalog: catalog)
                    }
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(width: layout.sideWidth(size))
            }
        } else {
            // Short screens (a closed Duo) in rooms where warnings come: one feedback line and no idle hint, for the
            // whole room (so the hand doesn't jump with each telegraph); the monster art gets the height.
            let squeeze = layout.tight && (client.roomKind == .elite || client.roomKind == .boss)
            VStack(alignment: .leading, spacing: 10) {
                roomHeader(raid)
                // Short screens (a closed Duo): the compact warning, so the monster art keeps its height.
                telegraphBanner(raid, compact: layout.tight)
                monsters(raid, catalog: catalog, selectedCard: selectedCard, layout: layout)
                party(raid, selectedCard: selectedCard, layout: layout)
                loot(raid, catalog: catalog, chips: true)
                if squeeze { feedbackLine } else { feedback }
                vitals(catalog, compact: squeeze)
                belt(raid, catalog: catalog)
                if !squeeze || selectedCard != nil || selectedBeltSlot != nil { hintRow(selectedCard) }
                hand(raid, catalog: catalog, size: size, layout: layout)
            }
        }
    }

    /// "ROOM 2/3 · ELITE · NORMAL" (the boss room: "BOSS · ROOM 3/3 · NORMAL"), the room clock (or ENRAGED!) and the score.
    private func roomHeader(_ raid: PlayerRaidView) -> some View {
        let room = "ROOM \((client.roomIndex ?? 0) + 1)" + (client.roomCount > 0 ? "/\(client.roomCount)" : "")
        let kind = client.roomKind
        let title = (kind == .boss ? "BOSS · " + room : room + (kind == .normal ? "" : " · " + kind.rawValue.uppercased()))
            + (client.difficulty.map { " · " + $0.title } ?? "")
        return HStack(spacing: 8) {
            Text(title)
                .font(.px(.caption, .bold)).foregroundStyle(kind == .boss ? Palette.gold : (kind == .elite ? Palette.warn : Palette.muted))
                .lineLimit(1).minimumScaleFactor(0.7)
            Spacer(minLength: 4)
            RoomClock(raid: raid)
            Text("SCORE \(NumberText.grouped(raid.score))").font(.px(.caption, .bold)).foregroundStyle(Palette.gold).lineLimit(1)
        }
    }

    /// The room's telegraph: a full-width warning when it's on you (a slam: everyone), a thin line when
    /// it's on a teammate; both carry the INTERRUPT button while your Interrupt is unused.
    @ViewBuilder
    private func telegraphBanner(_ raid: PlayerRaidView, compact: Bool = false) -> some View {
        if let m = raid.telegraph, let ability = client.catalog?.abilities[m.ability] {
            // A slam hits everyone; a charge warns in full only on the phone it's aimed at.
            let onMe = ability.kind == .slam || (m.abilityTarget != nil && m.abilityTarget == client.mySlot)
            let target = m.abilityTarget.flatMap { slot in raid.heroes.first { $0.slot == slot } }
            let alert = client.lastTargeted.flatMap { $0.monsterIndex == m.index ? $0 : nil }
            TelegraphBanner(monster: m, raid: raid, ability: ability, onMe: onMe,
                            targetLabel: target.map { heroLabel($0) } ?? "A HERO",
                            damage: onMe ? alert?.damage : nil,
                            // Off while a tap is in flight (InterruptGate): a double tap sends one Cast.
                            interruptReady: raid.interruptReady && !client.interruptPending, canAct: client.me?.down == false,
                            compact: compact,
                            pressed: { date in botGesture(now: BotClock.ms(at: date))?.kind == .interrupt },
                            onInterrupt: { client.interrupt(monster: m.index) },
                            onButtonFrame: { interruptFrame = $0 })
        }
    }

    /// "P2 MIRA" (a teammate) for warnings.
    private func heroLabel(_ h: PlayerHero) -> String {
        h.slot == client.mySlot ? "YOU" : "P\(h.slot + 1)" + (h.name.isEmpty ? "" : " " + h.name.uppercased())
    }

    /// The monster row. Its art takes the spare height (all of it in the wide layout).
    private func monsters(_ raid: PlayerRaidView, catalog: RaidCatalog?, selectedCard: RaidCard?, layout: PlayerLayout) -> some View {
        MonsterList(raid: raid, catalog: catalog, isWarrior: client.classID == "warrior", mySlot: client.mySlot,
                    armed: selectedCard?.isAttack == true && selectedCard?.targetsAll == false,
                    artMax: layout.wide ? .infinity : nil,
                    pops: client.pops,
                    onFrame: { index, frame in monsterFrames[index] = frame },
                    onRowFrame: { monsterRow = $0 }) { index in
            if let card = selectedCard, card.isAttack { client.cast(card, monster: index); selected = nil }
        }
    }

    /// The party: one row, or two to a row in the wide layout's side column.
    private func party(_ raid: PlayerRaidView, selectedCard: RaidCard?, layout: PlayerLayout) -> some View {
        // Compact cards for the whole room where warnings come (elite and boss rooms) or potions lie on the floor, so
        // the monsters (and the boss) keep their art and the party doesn't jump with every telegraph.
        PartyStrip(heroes: raid.heroes, mySlot: client.mySlot,
                   compact: layout.tight || client.roomKind == .elite || client.roomKind == .boss || !raid.loot.isEmpty, columns: layout.wide ? 2 : nil, pops: client.pops,
                   targetSlot: raid.telegraph.flatMap { m in client.catalog?.abilities[m.ability]?.kind == .charge ? m.abilityTarget : nil },
                   armed: selectedBeltSlot != nil || (selectedCard.map { !$0.isAttack && $0.target != .self } ?? false),
                   onFrame: { slot, frame in heroFrames[slot] = frame }) { slot in
            if let b = selectedBeltSlot, b < raid.belt.count {
                client.useItem(raid.belt[b], heroSlot: slot)
                selectedBeltSlot = nil
                return
            }
            guard let card = selectedCard, !card.isAttack else { return }
            client.cast(card, heroSlot: slot == client.mySlot ? nil : slot)
            selected = nil
        }
    }

    /// The potions on the floor. A Treasure room's floor (more than 4) as short chips, 4 to a row on a phone,
    /// so the potions don't take the monsters' art height.
    @ViewBuilder
    private func loot(_ raid: PlayerRaidView, catalog: RaidCatalog?, chips: Bool = false) -> some View {
        let full = raid.belt.count >= (catalog?.beltSlots ?? 2)
        if chips && raid.loot.count > 4 {
            let rows = stride(from: 0, to: raid.loot.count, by: 4).map { Array(raid.loot[$0..<min($0 + 4, raid.loot.count)]) }
            VStack(spacing: 6) {
                ForEach(rows.indices, id: \.self) { r in
                    HStack(spacing: 6) {
                        ForEach(rows[r], id: \.lootID) { loot in
                            let name = (catalog?.lootNames[loot.itemID] ?? "Potion").replacingOccurrences(of: " Potion", with: "")
                            lootButton(loot, full: full) {
                                Text(full ? "FULL" : name.uppercased()).font(.px(.caption, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                                    .frame(maxWidth: .infinity)
                            }
                        }
                        ForEach(0..<(4 - rows[r].count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 1) }
                    }
                }
            }
        } else {
            ForEach(raid.loot, id: \.lootID) { loot in
                lootButton(loot, full: full) {
                    Label(full ? "BELT FULL" : "GRAB \((catalog?.lootNames[loot.itemID] ?? "POTION").uppercased())", systemImage: "flask.fill")
                        .font(.px(.headline)).frame(maxWidth: .infinity)
                }
            }
        }
    }

    private func lootButton<L: View>(_ loot: (lootID: Int, itemID: UInt32), full: Bool, @ViewBuilder label: () -> L) -> some View {
        Button { client.claimLoot(loot.lootID) } label: { label() }
            .buttonStyle(.borderedProminent).tint(Palette.gold)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { lootFrames[loot.lootID] = $0 }
            .disabled(full || client.me?.down == true)
    }

    /// Your last cast and the last hit you took.
    @ViewBuilder
    private var feedback: some View {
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
    }

    /// The squeezed layout's feedback: one line, whichever came last, the hit on you or your cast result (`FeedbackLine`).
    @ViewBuilder
    private var feedbackLine: some View {
        if client.latestFeedback == .hurt, let hurt = client.lastHurt {
            Text(hurt.text).font(.px(.callout, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                .foregroundStyle(hurt.protected ? RaidElement.holy.color : Palette.warn)
                .id("hurt\(hurt.id)")
        } else if client.latestFeedback == .cast, let result = client.lastResult {
            Text(result.text).font(.px(.callout, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                .foregroundStyle(result.combo ? RaidElement.ice.color : (result.good ? Palette.gold : Palette.warn))
                .id(result.id)
        }
    }

    /// Your HP and power.
    @ViewBuilder
    private func vitals(_ catalog: RaidCatalog?, compact: Bool = false) -> some View {
        let myClass = catalog?.heroClass(client.classID)
        if let me = client.me {
            HPBarView(hp: me.hp, maxHp: me.maxHp, downMs: me.downMs, compact: compact)
            if me.life == .unconscious {
                Text("You're down. \(Int((Double(me.downMs) / 1000).rounded(.up))) s for a teammate to save you.")
                    .font(.px(.callout, .bold)).foregroundStyle(Palette.blood)
            }
        }
        TimelineView(.periodic(from: .now, by: 0.1)) { context in
            // "+6" for a moment when a room starts after the results (balance `raid.betweenRoomPower`).
            let refill = client.powerRefill.flatMap { context.date.timeIntervalSince($0.at) < 2.5 ? $0.amount : nil }
            PowerBarView(value: client.predictedPower(at: context.date), max: catalog?.powerMax ?? 10,
                         name: myClass?.powerName ?? "Power", color: myClass?.powerColor ?? .orange, compact: compact, refill: refill)
        }
    }

    private func hintRow(_ selectedCard: RaidCard?) -> some View {
        HStack {
            Text(selectedBeltSlot.flatMap { b in client.raid.flatMap { b < $0.belt.count ? $0.belt[b] : nil } }
                    .map { "\(client.catalog?.lootNames[$0] ?? "Potion"): tap a party card" } ?? hint(for: selectedCard))
                .font(.px(.caption)).foregroundStyle(Palette.muted)
            Spacer()
            if let card = selectedCard, card.target == .self || card.target == .allyOrSelf {
                Button("Cast on me") { client.cast(card); selected = nil }.font(.px(.caption, .bold))
            }
        }
    }

    /// Your hand, a row of 4, with the heal catch over it. Dead: "You died" (watch or leave) instead.
    @ViewBuilder
    private func hand(_ raid: PlayerRaidView, catalog: RaidCatalog?, size: CGSize, layout: PlayerLayout) -> some View {
        if client.me?.life == .dead {
            if !watching {
                DeadPanel(onWatch: { watching = true }, onLeave: { client.leave() })
            }
        } else {
            liveHand(raid, catalog: catalog, size: size, layout: layout)
                .onAppear { watching = false }
        }
    }

    private func liveHand(_ raid: PlayerRaidView, catalog: RaidCatalog?, size: CGSize, layout: PlayerLayout) -> some View {
        HStack(spacing: 8) {
            handCards(raid: raid, catalog: catalog, size: size, layout: layout)
        }
        .animation(.easeOut(duration: 0.2), value: raid.hand)
        .disabled(client.me?.down == true)
        .opacity(client.me?.down == true ? 0.4 : 1)
        .overlay {
            if let pending = client.pendingCatch {
                CatchOverlay(pending: pending, from: "P\(pending.fromSlot + 1)", hint: client.catalog?.healCatchText ?? "TAP OR SWIPE UP", compact: layout.tight) { success, accuracy in
                    client.answerCatch(success: success, accuracy: accuracy)
                }
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { catchFrame = $0 }
            }
        }
    }

    /// Your belt: potions you grabbed, to use on anyone (tap one, then a party card, or drag it there).
    @ViewBuilder
    private func belt(_ raid: PlayerRaidView, catalog: RaidCatalog?) -> some View {
        if client.me?.life != .dead {
            HStack(spacing: 8) {
                Text("BELT").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                ForEach(0..<(catalog?.beltSlots ?? 2), id: \.self) { i in
                    if i < raid.belt.count {
                        BeltPotion(name: catalog?.lootNames[raid.belt[i]] ?? "Potion", itemWireID: raid.belt[i],
                                   selected: selectedBeltSlot == i)
                            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { beltFrames[raid.belt[i]] = $0 }
                            .offset(draggingBelt == i ? beltOffset : .zero)
                            .zIndex(draggingBelt == i ? 2 : 0)
                            .onTapGesture { selectedBeltSlot = selectedBeltSlot == i ? nil : i; selected = nil }
                            .gesture(
                                DragGesture(minimumDistance: 8, coordinateSpace: .global)
                                    .onChanged { v in draggingBelt = i; beltOffset = v.translation }
                                    .onEnded { v in
                                        if let hero = heroUnder(v.location, raid: raid) { client.useItem(raid.belt[i], heroSlot: hero.slot) }
                                        withAnimation(.spring(duration: 0.2)) { beltOffset = .zero; draggingBelt = nil }
                                    }
                            )
                            .accessibilityAction(named: "Use on yourself") { client.useItem(raid.belt[i], heroSlot: nil) }
                    } else {
                        RoundedRectangle(cornerRadius: 8).strokeBorder(Palette.muted.opacity(0.4), style: StrokeStyle(lineWidth: 1.5, dash: [4, 3]))
                            .frame(width: 40, height: 34)
                            .accessibilityLabel("Empty belt slot")
                    }
                }
                Spacer(minLength: 0)
            }
            .disabled(client.me?.down == true)
            .opacity(client.me?.down == true ? 0.4 : 1)
            .zIndex(1)
        }
    }

    @ViewBuilder
    private func handCards(raid: PlayerRaidView, catalog: RaidCatalog?, size: CGSize, layout: PlayerLayout) -> some View {
        ForEach(raid.hand, id: \.self) { id in
            if let card = catalog?.card(id) {
                // Bot mode: every frame, so the card follows the bot's finger smoothly.
                TimelineView(.animation(minimumInterval: client.bot == nil ? 0.25 : nil)) { context in
                    let now = BotClock.ms(at: context.date)
                    let g = botGesture(now: now).flatMap { $0.kind == .card && $0.wireID == id ? $0 : nil }
                    let botDrag = g.flatMap { g in cardFrames[id].flatMap { BotFinger.drag(g, now: now, item: $0, to: botTarget(g)) } }
                    CardView(card: card, affordable: Double(card.cost) <= client.predictedPower(at: context.date) + 0.001,
                             lifted: selected == id || (g.map { BotFinger.pressing($0, now: now) } ?? false),
                             glowMatch: card.element != nil && raid.monsters.contains { $0.alive && $0.glow == card.element },
                             comboHint: raid.frozen && card.element == .physical && card.isAttack,
                             minHeight: layout.cardMinHeight, maxHeight: layout.cardMaxHeight)
                        .offset(botDrag ?? (dragging == id ? dragOffset : .zero))
                }
                // The card's place in the hand (outside the offset, so a drag doesn't move it).
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { cardFrames[id] = $0 }
                .zIndex(dragging == id || botGesture(now: BotClock.nowMs())?.wireID == id ? 1 : 0)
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
                            client.aim(x: rowFraction(value.location.x), y: value.location.y / max(size.height, 1), card: id)
                        }
                        .onEnded { value in
                            // A support card dropped on a party card is played on them (if it can be);
                            // otherwise: dropped on a monster, dragged up past the line, or flicked up.
                            if !card.isAttack, let hero = heroUnder(value.location, raid: raid) {
                                if accepts(card, hero) {
                                    client.cast(card, heroSlot: hero.slot == client.mySlot ? nil : hero.slot)
                                    selected = nil
                                }
                            } else if (card.isAttack && monsterUnder(value.location, raid: raid) != nil)
                                        || value.translation.height < -90 || value.predictedEndTranslation.height < -260 {
                                release(card, at: value.location, raid: raid)
                            }
                            client.endAim()
                            withAnimation(.spring(duration: 0.2)) { dragOffset = .zero; dragging = nil }
                        }
                )
                .accessibilityElement(children: .combine)
                .accessibilityAction(named: "Cast") { release(card, at: CGPoint(x: monsterRow.midX, y: monsterRow.midY), raid: raid) }
            }
        }
    }

    /// The living monster whose tile is under `point` (global), if any.
    /// The party member whose card is under `point` (global), if any.
    private func heroUnder(_ point: CGPoint, raid: PlayerRaidView) -> PlayerHero? {
        raid.heroes.first { heroFrames[$0.slot]?.contains(point) == true }
    }

    /// Whether a support card can be played on `hero` (the same rule as picking them with a tap).
    private func accepts(_ card: RaidCard, _ hero: PlayerHero) -> Bool {
        let isMe = hero.slot == client.mySlot
        switch card.target {
        case .monster: return false
        case .self: return isMe
        case .ally: return !isMe && (card.name == "Revive" ? hero.down : !hero.down)
        case .allyOrSelf: return !hero.down
        }
    }

    private func monsterUnder(_ point: CGPoint, raid: PlayerRaidView) -> Int? {
        raid.monsters.first { $0.alive && monsterFrames[$0.index]?.contains(point) == true }?.index
    }

    /// `x` (global) as a share of the monster row, 0…1. With one column the row spans the screen,
    /// so this is the finger's place across the screen; in the wide layout it's clamped to the row.
    private func rowFraction(_ x: CGFloat) -> Double {
        guard monsterRow.width > 0 else { return 0.5 }
        return min(1, max(0, (x - monsterRow.minX) / monsterRow.width))
    }

    /// A card released at `point` (global): attacks go to the monster dropped on, else the one under
    /// the finger's place across the monster row; teammate cards need a pick unless there's only one
    /// teammate; self cards just go.
    private func release(_ card: RaidCard, at point: CGPoint, raid: PlayerRaidView) {
        if card.isAttack {
            let living = raid.monsters.filter(\.alive)
            let x = rowFraction(point.x)
            let index = monsterUnder(point, raid: raid)
                ?? (living.isEmpty ? nil : living[min(living.count - 1, max(0, Int(x * Double(living.count))))].index)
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

    // MARK: Bot mode

    /// Bot mode on: hero "Bot <Class>" (made once, with a random portrait), then the client's bot.
    private func startBot(_ settings: BotSettings) {
        // Mid-raid the seat keeps its hero (and class): the bot just takes over.
        if client.inRaid { client.startBot(settings); return }
        let name = "Bot \(client.catalog?.heroClass(settings.classID)?.name ?? settings.classID)"
        if let hero = roster.characters.first(where: { $0.name == name }) {
            roster.select(hero.id)
        } else {
            let hero = HeroCharacter(name: name, classID: settings.classID, portraitID: Portraits.ids.randomElement() ?? 1)
            roster.save(hero)
            roster.select(hero.id)
        }
        client.startBot(settings)
    }

    /// CLEAR PLAYERS FROM DEVICE: bot mode off, out of the table or Arena match (the host frees the seat),
    /// every hero gone (`CharacterRoster.removeAll`), and straight to hero creation. Network and event stay.
    private func clearPlayers() {
        client.stopBot()
        if client.hostPeerKey != nil || client.phase != .idle { client.leave() }
        if arena.phase != .lobby { arena.leave() }
        roster.removeAll()
        // A fresh player id and no remembered code: the old seat can't be reclaimed by the next person.
        client.resetPlayer()
        arena.setPlayerID(client.playerIDData)
        mode = "raid"
        AppLog.log("players cleared from this device")
        // After the sheet has gone: open the spellbook on a new hero.
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 500_000_000)
            book = .new
        }
    }

    /// The bot's current move (being acted out, or just released).
    private func botGesture(now: Int64) -> BotGestureSnapshot? {
        guard client.bot != nil else { return nil }
        return client.botGestures.last { now >= $0.startMs && now <= $0.releaseMs + BotFinger.fadeMs }
    }

    private func botTarget(_ g: BotGestureSnapshot) -> CGRect? {
        // A tap stays on its button (an Interrupt names the monster, but the finger doesn't go there).
        if g.kind == .interrupt || g.kind == .continueRoom { return nil }
        return g.targetMonster.flatMap { monsterFrames[$0] } ?? g.targetHero.flatMap { heroFrames[$0] }
    }

    private func botSource(_ g: BotGestureSnapshot) -> CGRect? {
        switch g.kind {
        case .card: cardFrames[g.wireID]
        case .potion: beltFrames[g.wireID]
        case .loot: lootFrames[Int(g.wireID)]
        case .catchHeal: catchFrame
        case .interrupt: interruptFrame
        case .continueRoom: continueFrame
        }
    }

    /// The bot's finger over the whole screen.
    @ViewBuilder
    private var botFingerLayer: some View {
        if client.bot != nil, inRoom {
            GeometryReader { geo in
                TimelineView(.animation) { context in
                    let now = BotClock.ms(at: context.date)
                    let origin = geo.frame(in: .global).origin
                    if let g = botGesture(now: now), let from = botSource(g), let p = BotFinger.at(g, now: now, from: from, to: botTarget(g)) {
                        BotFingerDot(point: CGPoint(x: p.x - origin.x, y: p.y - origin.y),
                                     pressed: now <= g.releaseMs, missed: !g.hit && now >= g.releaseMs)
                    }
                }
            }
            .allowsHitTesting(false)
        }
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
    /// Your seat: a charge on you reads "YOU".
    var mySlot: Int? = nil
    let armed: Bool
    /// Tallest the art may grow (nil: 170 for a lone monster, else 104; infinity: as big as fits, but
    /// never taller than wide). It shrinks when space is short.
    var artMax: CGFloat? = nil
    /// Recent pops; each tile shows its own.
    var pops: [Pop] = []
    /// A boss room: the boss's art height as measured; the other monsters' art is sized from it.
    @State private var bossArtHeight: CGFloat = 0
    /// Each tile's frame and the row's frame, in global coordinates (drop targets for dragged cards).
    var onFrame: (Int, CGRect) -> Void = { _, _ in }
    var onRowFrame: (CGRect) -> Void = { _ in }
    let onTap: (Int) -> Void

    var body: some View {
        VStack(spacing: 6) {
            // The boss's tile is wider (and its art taller): drawn larger, as the host does.
            // In a boss room on a phone (one column), the others' art is capped at `besideBoss` of the boss's
            // measured art, so the boss is drawn larger in every state, warnings included, whatever height is left.
            let bossRow = raid.monsters.count > 1 && raid.monsters.contains(where: \.boss) && artMax != .infinity
            WeightedRow(spacing: 8, weights: raid.monsters.map { $0.boss && raid.monsters.count > 1 ? MonsterTile.bossWeight : 1 }) {
                ForEach(raid.monsters) { m in
                    MonsterTile(monster: m, name: catalog?.monsterNames[m.wireID] ?? "—", isWarrior: isWarrior,
                                armed: armed && m.alive, large: raid.monsters.count == 1 || m.boss,
                                artMax: tileArtMax(m, bossRow: bossRow),
                                artWireID: catalog?.monsterArt[m.wireID] ?? m.wireID,
                                telegraph: telegraph(m),
                                // Every tile keeps the telegraph line's height, so the one winding up (often the boss) keeps its art size.
                                reserveTelegraphLine: raid.telegraph != nil,
                                onArtHeight: bossRow && m.boss ? { bossArtHeight = $0 } : nil)
                        .overlay { PopLayer(pops: pops.filter { $0.target == .monster(index: m.index) }) }
                        .onTapGesture { if m.alive { onTap(m.index) } }
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onFrame(m.index, $0) }
                        .accessibilityAddTraits(.isButton)
                        .accessibilityHint(armed ? "Casts the selected card at it" : "Select a card first")
                }
            }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onRowFrame($0) }
            if raid.cleared {
                Text("ROOM CLEARED").font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
            }
        }
    }

    /// How tall `m`'s art may grow (see `MonsterTile.artMax`).
    private func tileArtMax(_ m: PlayerMonster, bossRow: Bool) -> CGFloat? {
        if bossRow && !m.boss { return (bossArtHeight > 0 ? bossArtHeight : MonsterTile.bossArt) * MonsterTile.besideBoss }
        guard let artMax else { return nil }
        return raid.monsters.count == 1 || m.boss ? artMax : artMax * 0.65
    }

    /// The ability `m` is winding up, for its tile: name, who it's aimed at, and the countdown.
    private func telegraph(_ m: PlayerMonster) -> MonsterTile.Telegraph? {
        guard m.telegraphing, let ability = catalog?.abilities[m.ability] else { return nil }
        let target = ability.kind == .slam || m.abilityTarget == nil ? "ALL"
            : (m.abilityTarget == mySlot ? "YOU" : "P\((m.abilityTarget ?? 0) + 1)")
        let raid = raid
        return MonsterTile.Telegraph(name: ability.name.uppercased(), signature: ability.signature, target: target,
                                     msLeft: { raid.abilityMsLeft(m, at: $0) })
    }
}

struct MonsterTile: View {
    let monster: PlayerMonster
    let name: String
    let isWarrior: Bool
    let armed: Bool
    let large: Bool
    var artMax: CGFloat? = nil
    /// The sprite to draw: the monster's own (`monster_<wireId>`, castle and jungle monsters, Count Vharos, Gorrax, the Iron Tyrant),
    /// or for a boss still borrowing art (balance `art`) that elite's.
    var artWireID: UInt32? = nil
    /// The ability it's winding up, if any.
    var telegraph: Telegraph? = nil
    /// Another monster is winding up: keep an empty line where the telegraph would be.
    var reserveTelegraphLine = false
    /// The art's measured height, for the boss in a boss room (the others are sized from it).
    var onArtHeight: ((CGFloat) -> Void)? = nil

    /// The boss tile's width against a normal tile's (Android's `BOSS_WEIGHT`).
    static let bossWeight: CGFloat = 1.4
    /// A boss room on a phone: the others' art as a share of the boss's (and a first guess at the boss's, before it's measured). Android's `BESIDE_BOSS`, `BOSS_ART`.
    static let bossArt: CGFloat = 124
    static let besideBoss: CGFloat = 0.7

    struct Telegraph {
        let name: String
        let signature: Bool
        /// "YOU", "P2" or "ALL".
        let target: String
        let msLeft: (Date) -> Int
    }

    private var accent: Color { monster.glow?.color ?? Palette.muted }

    var body: some View {
        VStack(spacing: 4) {
            ZStack {
                if let glow = monster.glow, monster.alive {
                    Circle().fill(glow.color.opacity(0.35)).blur(radius: 18).padding(10)
                }
                if let cg = MonsterArt.cgImage(wireID: artWireID ?? monster.wireID) {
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
            // Full size when there's room; shrinks (to 44) before anything else when the screen is short.
            .frame(minHeight: 44, maxHeight: artMax ?? (large ? 170 : 104))
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { onArtHeight?($0) }
            // Unbounded (wide layout): no taller than wide, so several monsters stay short tiles.
            .modifier(SquareAtMost(on: artMax == .infinity))
            .opacity(monster.alive ? 1 : 0.3)
            .grayscale(monster.alive ? 0 : 1)

            // Beside the name, not on the art: the tag never covers the sprite or its damage numbers.
            HStack(spacing: 4) {
                if monster.boss { BossTag() }
                Text(name.uppercased()).font(.px(.caption2, .bold))
                    .foregroundStyle(monster.alive ? (monster.boss ? Palette.gold : Palette.text) : Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.6)
            }
            if !(telegraph != nil && monster.alive) && reserveTelegraphLine {
                Text(" ").font(.px(.caption2, .bold)).accessibilityHidden(true)
            }
            if let telegraph, monster.alive {
                TimelineView(.periodic(from: .now, by: 0.1)) { context in
                    Text("\(telegraph.name) \(TelegraphText.seconds(telegraph.msLeft(context.date))) · \(telegraph.target)")
                        .font(.px(.caption2, .bold))
                        .foregroundStyle(monster.frozen ? RaidElement.ice.color : (telegraph.signature ? Palette.gold : Palette.warn))
                        .lineLimit(1).minimumScaleFactor(0.6)
                }
            }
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
                // The boss skips this line: its art gets the height.
                if !monster.boss {
                    Text("no weakness showing").font(.px(.caption2)).foregroundStyle(Palette.muted).lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            let tags = [monster.frozen ? (isWarrior ? "FROZEN · SHATTER IT" : "FROZEN") : nil,
                        monster.poisoned ? "POISON · FIRE = FLARE" : nil,
                        monster.marked ? "MARKED +50%" : nil].compactMap { $0 }
            // The boss drops its combo hint while a warning is up: its art gets the height.
            if monster.alive, !tags.isEmpty, !(monster.boss && reserveTelegraphLine) {
                Text(tags.joined(separator: " · ")).font(.px(.caption2, .bold))
                    .foregroundStyle(monster.frozen ? RaidElement.ice.color : (monster.marked ? RaidElement.holy.color : RaidElement.poison.color))
                    .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.7)
            }
        }
        .padding(8)
        .frame(maxWidth: .infinity)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        // Each monster's own color (by position), matching the damage numbers it deals.
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : (telegraph != nil && monster.alive ? Palette.warn : Palette.monster(monster.index)),
                                                           lineWidth: armed || (telegraph != nil && monster.alive) ? 3 : 2))
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(monster.boss ? "Boss " : "")\(name), \(monster.hpPercent) percent\(monster.glow.map { ", weak to \($0.label)" } ?? "")\(telegraph.map { ", winding up \($0.name) on \($0.target)" } ?? "")")
    }
}

/// Teammates (and you) as small character sheets in the PixelLab frame: portrait, name, class, HP,
/// and status. Tap one to play the selected support card on them.
struct PartyStrip: View {
    let heroes: [PlayerHero]
    let mySlot: Int?
    /// Short screens: one-line cards (small portrait, name, HP) in a thin frame.
    var compact = false
    /// Cards per row (the wide layout's side column uses 2); nil keeps everyone on one row.
    var columns: Int? = nil
    /// Recent pops; each card shows its own.
    var pops: [Pop] = []
    /// The hero a charge is winding up on: their card gets a TARGET! tag.
    var targetSlot: Int? = nil
    let armed: Bool
    /// Each card's frame (global, by slot), for dropping support cards on it.
    var onFrame: ((Int, CGRect) -> Void)? = nil
    let onTap: (Int) -> Void

    var body: some View {
        if let columns {
            Grid(horizontalSpacing: 6, verticalSpacing: 6) {
                ForEach(Array(stride(from: 0, to: heroes.count, by: columns)), id: \.self) { start in
                    GridRow {
                        ForEach(heroes[start..<min(start + columns, heroes.count)]) { card($0) }
                        // Keep a short last row's cards the same width as the others.
                        ForEach(0..<(columns - min(columns, heroes.count - start)), id: \.self) { _ in Color.clear.frame(height: 1) }
                    }
                }
            }
        } else {
            HStack(spacing: 6) {
                ForEach(heroes) { card($0) }
            }
        }
    }

    private func card(_ h: PlayerHero) -> some View {
        HeroCard(hero: h, isMe: h.slot == mySlot, armed: armed, compact: compact)
            .overlay(alignment: .top) { if h.slot == targetSlot && !h.down { TargetTag() } }
            .overlay { PopLayer(pops: pops.filter { $0.target == .hero(slot: h.slot) }) }
            .onTapGesture { onTap(h.slot) }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onFrame?(h.slot, $0) }
    }
}

struct HeroCard: View {
    let hero: PlayerHero
    let isMe: Bool
    let armed: Bool
    var compact = false

    var body: some View {
        Group {
            if compact { compactBody } else { fullBody }
        }
        .modifier(HeroLifeLook(hero: hero, compact: compact))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : .clear, lineWidth: 3).shadow(color: Palette.gold, radius: armed ? 6 : 0))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(isMe ? "You" : "Player \(hero.slot + 1)"), \(hero.classID), \(stateText)")
        .accessibilityAddTraits(.isButton)
    }

    private var slotColor: Color { Palette.slots[hero.slot % Palette.slots.count] }

    private var stateText: String {
        let secs = Int((Double(hero.downMs) / 1000).rounded(.up))
        var text = switch hero.life {
        case .dead: "dead"
        case .unconscious: "unconscious, \(secs) seconds to save"
        case .up: "\(NumberText.grouped(hero.hp)) of \(NumberText.grouped(hero.maxHp)) HP"
        }
        if hero.away { text += ", disconnected, protected" }
        return text
    }

    private var hpBar: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.black.opacity(0.6))
                Capsule().fill(hero.hpFraction < 0.3 ? Palette.warn : Palette.ok).frame(width: geo.size.width * hero.hpFraction)
            }
        }
        .frame(height: 5)
    }

    private var hpText: some View {
        Text(hero.life == .dead ? "DEAD" : (hero.life == .unconscious ? "DYING \(Int((Double(hero.downMs) / 1000).rounded(.up)))s" : "\(NumberText.grouped(hero.hp))/\(NumberText.grouped(hero.maxHp))"))
            .font(.px(size: 9, .bold))
            .foregroundStyle(hero.down ? Palette.warn : Palette.text)
    }

    /// About 60 pt tall: portrait beside name and HP, HP bar under.
    private var compactBody: some View {
        VStack(spacing: 4) {
            HStack(spacing: 5) {
                ZStack(alignment: .bottomTrailing) {
                    PortraitBadge(id: hero.portraitID, size: 26)
                        .grayscale(hero.down ? 1 : 0)
                    if hero.shielded {
                        Image(systemName: "shield.fill").font(.px(size: 8)).foregroundStyle(RaidElement.holy.color)
                    }
                }
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 2) {
                        Text(isMe ? "YOU" : "P\(hero.slot + 1)").font(.px(.caption2, .bold)).foregroundStyle(slotColor)
                        if hero.bot { BotTag() }
                        if hero.guarded { Image(systemName: "person.2.fill").foregroundStyle(.orange) }
                        if hero.taunting { Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(Palette.warn) }
                    }
                    .font(.px(size: 8))
                    hpText
                }
                .lineLimit(1).minimumScaleFactor(0.7)
                Spacer(minLength: 0)
            }
            hpBar
        }
        // Narrow sides so "140/140" fits four to a row on a 360 pt screen.
        .padding(.horizontal, 8).padding(.vertical, 12)
        .frame(maxWidth: .infinity)
        .background(FramePanel("hero_card_frame", pixelScale: 0.28))
    }

    private var fullBody: some View {
        VStack(spacing: 3) {
            ZStack(alignment: .bottomTrailing) {
                PortraitBadge(id: hero.portraitID, size: 46)
                    .grayscale(hero.down ? 1 : 0)
                if hero.shielded {
                    Image(systemName: "shield.fill").font(.px(.caption2)).foregroundStyle(RaidElement.holy.color)
                        .padding(3).background(Palette.background.opacity(0.85), in: Circle())
                }
            }
            HStack(spacing: 3) {
                Text(isMe ? "YOU" : "P\(hero.slot + 1)").font(.px(.caption2, .bold)).foregroundStyle(slotColor)
                if hero.bot { BotTag() }
            }
            Text(hero.classID.capitalized).font(.px(size: 9, .semibold)).foregroundStyle(Palette.muted)
            hpBar
            hpText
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
    }
}

struct HPBarView: View {
    let hp: Int
    let maxHp: Int
    let downMs: Int
    /// One row (label, bar, numbers) for the squeezed layout on short screens.
    var compact = false

    var body: some View {
        Group {
            if compact {
                HStack(spacing: 8) {
                    label.lineLimit(1).fixedSize()
                    bar
                    numbers.lineLimit(1).fixedSize()
                }
            } else {
                VStack(alignment: .leading, spacing: 3) {
                    HStack {
                        label
                        Spacer()
                        numbers
                    }
                    bar
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel(downMs > 0 ? "Knocked down" : "HP \(NumberText.grouped(hp)) of \(NumberText.grouped(maxHp))")
    }

    private var label: some View {
        Text(downMs > 0 ? "\(compact ? "DOWN" : "UNCONSCIOUS") · \(Int((Double(downMs) / 1000).rounded(.up))) S\(compact ? "" : " TO BE SAVED")" : "HP")
            .font(.px(.caption, .bold)).foregroundStyle(downMs > 0 ? Palette.warn : Palette.muted)
    }

    private var numbers: some View {
        Text("\(NumberText.grouped(hp)) / \(NumberText.grouped(maxHp))").font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
    }

    private var bar: some View {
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
}

/// "Heal incoming": a timing bar with a sweet spot. Tap (or swipe up) while the marker is in the gold zone.
struct CatchOverlay: View {
    let pending: PendingCatch
    let from: String
    /// "TAP OR SWIPE UP · MISS …% · CATCH …% · PERFECT …%" (RaidCatalog.healCatchText, from balance `heal`).
    let hint: String
    /// It covers the hand, which is short on a short screen: no sparkles, less padding.
    var compact = false
    let answer: (Bool, Double) -> Void
    /// Where the marker is perfect, as a share of the window.
    static let sweet = 0.6

    var body: some View {
        TimelineView(.animation) { context in
            let progress = context.date.timeIntervalSince(pending.receivedAt) * 1000 / Double(max(1, pending.windowMs))
            VStack(spacing: compact ? 6 : 10) {
                Text("HEAL INCOMING FROM \(from)").font(.px(.headline)).foregroundStyle(Palette.ok)
                if !compact {
                    Image(systemName: "sparkles").font(.px(size: 44)).foregroundStyle(RaidElement.holy.color)
                        .scaleEffect(1 + 0.15 * sin(progress * 12))
                }
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.black.opacity(0.6))
                        Capsule().fill(Palette.gold.opacity(0.7))
                            .frame(width: geo.size.width * 0.2).offset(x: geo.size.width * (Self.sweet - 0.1))
                        Rectangle().fill(.white).frame(width: 4).offset(x: geo.size.width * min(1, progress))
                    }
                }
                .frame(height: 14)
                Text(hint).font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
            }
            .padding(compact ? 10 : 16)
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
    /// One row (name, pips, numbers) for the squeezed layout on short screens.
    var compact = false
    /// The power a new room just added after the results ("+6"), shown for a moment.
    var refill: Int? = nil

    @ViewBuilder
    private var refillTag: some View {
        if let refill {
            Text("+\(refill)").font(.px(.caption, .heavy)).foregroundStyle(Palette.ok).lineLimit(1).fixedSize()
                .transition(.opacity)
                .accessibilityLabel("\(refill) power for the new room")
        }
    }

    var body: some View {
        Group {
            if compact {
                HStack(spacing: 8) {
                    Text(name.uppercased()).font(.px(.caption)).foregroundStyle(Palette.muted).lineLimit(1).fixedSize()
                    pips
                    refillTag
                    Text("\(Int(value)) / \(max)").font(.px(.caption, .bold)).foregroundStyle(color).lineLimit(1).fixedSize()
                }
            } else {
                VStack(alignment: .leading, spacing: 3) {
                    HStack {
                        Text(name.uppercased()).font(.px(.caption)).foregroundStyle(Palette.muted)
                        Spacer()
                        refillTag
                        Text("\(Int(value)) / \(max)").font(.px(.caption, .bold)).foregroundStyle(color)
                    }
                    pips
                }
            }
        }
        .accessibilityElement()
        .accessibilityLabel("\(name) \(Int(value)) of \(max)")
    }

    private var pips: some View {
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
}

struct CardView: View {
    let card: RaidCard
    let affordable: Bool
    let lifted: Bool
    let glowMatch: Bool
    let comboHint: Bool
    /// Shorter on short screens (PlayerLayout.tight) so the whole hand stays on screen.
    var minHeight: CGFloat = 120
    var maxHeight: CGFloat = 140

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
        .frame(maxWidth: .infinity, minHeight: minHeight, maxHeight: maxHeight, alignment: .topLeading)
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

/// Fits the content in a square (no taller than wide) when `on`; otherwise leaves it as it is.
private struct SquareAtMost: ViewModifier {
    let on: Bool
    func body(content: Content) -> some View {
        if on { content.aspectRatio(1, contentMode: .fit) } else { content }
    }
}

/// A hero card's life state on top of the card: unconscious (grey, red filling from the top over the
/// revive window, seconds left), dead (faded card under a big skull, red outline), disconnected
/// (faded in a golden protection bubble, "DISCONNECTED", then "AWAY" when the bubble runs out).
private struct HeroLifeLook: ViewModifier {
    let hero: PlayerHero
    let compact: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var leftFraction: Double {
        hero.reviveWindowMs > 0 ? min(1, max(0, Double(hero.downMs) / Double(hero.reviveWindowMs))) : 0
    }

    func body(content: Content) -> some View {
        content
            .grayscale(hero.life == .up && !hero.away ? 0 : 1)
            .opacity(hero.life == .dead || hero.away ? 0.45 : 1)
            .overlay(alignment: .top) {
                if hero.life == .unconscious {
                    GeometryReader { geo in
                        LinearGradient(colors: [Palette.blood.opacity(0.7), Palette.blood.opacity(0.45)], startPoint: .top, endPoint: .bottom)
                            .frame(height: geo.size.height * (1 - leftFraction))
                            .animation(reduceMotion ? nil : .linear(duration: 0.1), value: hero.downMs)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                    .allowsHitTesting(false)
                }
            }
            .overlay {
                if hero.life == .unconscious {
                    pill("\(Int((Double(hero.downMs) / 1000).rounded(.up)))s", fg: Palette.text, bg: Color.black.opacity(0.7))
                } else if hero.life == .dead {
                    PixelSkull().frame(width: compact ? 30 : 60, height: compact ? 30 : 60).opacity(0.9)
                } else if hero.away {
                    pill(hero.shieldMs > 0 ? "DISCONNECTED" : "AWAY", fg: Palette.background, bg: Palette.gold)
                }
            }
            .overlay(
                RoundedRectangle(cornerRadius: 10)
                    .stroke(hero.life == .dead ? Palette.blood : (hero.away ? Palette.gold.opacity(0.85) : .clear), lineWidth: 3)
            )
            .shadow(color: hero.away && hero.shieldMs > 0 ? Palette.gold.opacity(0.7) : .clear, radius: 12)
    }

    private func pill(_ text: String, fg: Color, bg: Color) -> some View {
        Text(text).font(.px(size: compact ? 9 : 11, .bold)).foregroundStyle(fg)
            .lineLimit(1).minimumScaleFactor(0.6)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(bg, in: RoundedRectangle(cornerRadius: 4))
    }
}

/// A 16 × 16 pixel skull (dead heroes). Twin of Android's `PixelSkull`.
struct PixelSkull: View {
    static let rows = [
        "................",
        "................",
        "....########....",
        "...##########...",
        "..############..",
        "..############..",
        "..##XXX##XXX##..",
        "..##XXX##XXX##..",
        "..##XXX##XXX##..",
        "...####XX####...",
        "...##########...",
        ".....#X##X#.....",
        ".....######.....",
        "................",
        "................",
        "................",
    ]

    var body: some View {
        Canvas { ctx, size in
            let cell = min(size.width, size.height) / 16
            for (y, row) in Self.rows.enumerated() {
                for (x, ch) in row.enumerated() where ch != "." {
                    let rect = CGRect(x: CGFloat(x) * cell, y: CGFloat(y) * cell, width: cell + 0.5, height: cell + 0.5)
                    ctx.fill(Path(rect), with: .color(ch == "#" ? Palette.text : Palette.background))
                }
            }
        }
        .shadow(color: .black, radius: 0, x: 1, y: 2)
        .accessibilityHidden(true)
    }
}

/// One potion in the belt.
struct BeltPotion: View {
    let name: String
    let itemWireID: UInt32
    let selected: Bool

    /// Health Potion red, Surge Potion gold (loot wire ids 601 / 602).
    private var color: Color { itemWireID == 601 ? Palette.blood : Palette.gold }

    var body: some View {
        Image(systemName: "flask.fill")
            .font(.px(size: 18, .bold))
            .foregroundStyle(color)
            .frame(width: 40, height: 34)
            .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(selected ? Palette.gold : color.opacity(0.6), lineWidth: selected ? 3 : 1.5))
            .accessibilityElement()
            .accessibilityLabel(name)
            .accessibilityHint("Tap, then a party card, to use it on them. Or drag it onto a party card.")
            .accessibilityAddTraits(.isButton)
    }
}

/// Dead: keep watching the raid (no hand) or leave for the menu.
struct DeadPanel: View {
    let onWatch: () -> Void
    let onLeave: () -> Void

    var body: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                PixelSkull().frame(width: 40, height: 40)
                Text("YOU DIED").font(.px(size: 26, .heavy)).foregroundStyle(Palette.blood)
            }
            Text("Nobody saved you in time. Watch the rest of the raid, or leave.").font(.px(.callout)).foregroundStyle(Palette.text)
                .multilineTextAlignment(.center)
            HStack(spacing: 12) {
                PixelButton("WATCH", icon: "eye", compact: true, action: onWatch)
                PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true, tint: Palette.blood, action: onLeave)
            }
        }
        .padding(14)
        .frame(maxWidth: .infinity)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Palette.blood, lineWidth: 2))
    }
}

/// The raid is over: victory (the boss fell), defeat (nobody left standing) or ended by the host.
struct ResultsPanel: View {
    let results: RaidResults
    /// This phone's prize code for the run (nil: a bot, or none).
    var claim: LocalClaim?
    var status: DittoStatus?
    var compact = false
    let onLeave: () -> Void

    var body: some View {
        VStack(spacing: compact ? 8 : 14) {
            if results.victory { PixelCrown().frame(width: compact ? 48 : 72, height: compact ? 48 : 72) }
            else if results.defeat { PixelSkull().frame(width: compact ? 48 : 72, height: compact ? 48 : 72) }
            Text(results.title).font(.px(size: compact ? 30 : 40, .heavy))
                .foregroundStyle(results.defeat ? Palette.blood : Palette.gold)
            if results.victory {
                Text("The boss is defeated!").font(.px(.title3, .bold)).foregroundStyle(Palette.gold)
            }
            Text("Rooms cleared: \(results.roomsCleared)\(results.roomCount > 0 ? "/\(results.roomCount)" : "")").font(.px(.title3, .bold)).foregroundStyle(Palette.text)
            Text("Score: \(NumberText.grouped(results.score))").font(.px(.title3, .bold)).foregroundStyle(Palette.gold)
            if let claim, let status { ClaimCodeCard(claim: claim, status: status, compact: compact) }
            Text("Waiting for the host to start the next raid…").font(.px(.callout)).foregroundStyle(Palette.muted)
            PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true, action: onLeave)
        }
        .padding(20)
        .frame(maxWidth: .infinity)
    }
}

// MARK: Telegraphs, the room clock, the boss (challenge engine slice 1). Twins of Android's in MainActivity.kt.

/// Countdown and clock text, the same on both platforms.
enum TelegraphText {
    /// "2.4s".
    static func seconds(_ ms: Int) -> String { String(format: "%.1fs", Double(max(0, ms)) / 1000) }
    /// "1:05" (rounded up, so it reads 0:01 until the clock runs out).
    static func clock(_ ms: Int) -> String {
        let s = (max(0, ms) + 999) / 1000
        return "\(s / 60):" + String(format: "%02d", s % 60)
    }
}

/// The room clock in the room header, orange in the last 10 s; "ENRAGED!" (pulsing, blood red) once it ran out.
struct RoomClock: View {
    let raid: PlayerRaidView

    var body: some View {
        if raid.enraged && !raid.cleared {
            TimelineView(.periodic(from: .now, by: 0.25)) { context in
                let on = Int(context.date.timeIntervalSinceReferenceDate * 3) % 2 == 0
                Text("ENRAGED!").font(.px(.caption, .heavy)).foregroundStyle(Palette.blood).opacity(on ? 1 : 0.55)
                    .accessibilityLabel("The monsters are enraged")
            }
        } else if !raid.monsters.isEmpty && raid.roomMsLeft > 0 {
            TimelineView(.periodic(from: .now, by: 0.25)) { context in
                let ms = raid.roomMsLeft(at: context.date)
                Text(TelegraphText.clock(ms)).font(.px(.caption, .bold))
                .foregroundStyle(ms <= 10_000 ? Palette.warn : Palette.muted)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(ms / 1000) seconds before the monsters enrage")
            }
        }
    }
}

/// The room's telegraph. On you (or a slam): a full-width warning with the ability, the countdown and
/// its sweep, the counters it accepts and the hit it would deal. On a teammate: one line. Both carry
/// the INTERRUPT button while your Interrupt is unused ("INTERRUPT USED" after).
struct TelegraphBanner: View {
    let monster: PlayerMonster
    let raid: PlayerRaidView
    let ability: RaidAbility
    let onMe: Bool
    /// The charge's target ("P2 MIRA"), for the teammate line.
    let targetLabel: String
    /// From Targeted: what it would deal you uncountered.
    let damage: Int?
    /// Your Interrupt for the run is unused.
    let interruptReady: Bool
    /// You're up (a knocked-down hero can't interrupt).
    let canAct: Bool
    /// Short screens (PlayerLayout.tight, one column): the full warning in two short rows, so the monster
    /// art keeps its height. Android's twin is the `compact` TelegraphBanner in MainActivity.kt.
    var compact = false
    /// The bot's finger is tapping the button (read every frame).
    var pressed: (Date) -> Bool = { _ in false }
    let onInterrupt: () -> Void
    /// The button's frame (global), nil once it's gone (the bot finger's source).
    var onButtonFrame: (CGRect?) -> Void = { _ in }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.1)) { context in
            let ms = raid.abilityMsLeft(monster, at: context.date)
            let color = monster.frozen ? RaidElement.ice.color : (ability.signature ? Palette.gold : Palette.warn)
            // The last second flashes.
            let flash = ms < 1000 && Int(context.date.timeIntervalSinceReferenceDate * 6) % 2 == 0
            let pressing = pressed(context.date)
            if onMe {
                if compact { compactFull(ms: ms, color: color, flash: flash, pressing: pressing) }
                else { full(ms: ms, color: color, flash: flash, pressing: pressing) }
            } else { line(ms: ms, color: color, pressing: pressing) }
        }
    }

    private var title: String {
        ability.kind == .slam ? "\(ability.name.uppercased()) · EVERYONE" : "\(ability.name.uppercased()) ON YOU"
    }

    private func full(ms: Int, color: Color, flash: Bool, pressing: Bool) -> some View {
        let fraction = monster.abilityWindupMs > 0 ? min(1, Double(ms) / Double(monster.abilityWindupMs)) : 0
        // The title row spans the banner; the sweep, counters and the hit sit beside the INTERRUPT button.
        return VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Image(systemName: "exclamationmark.triangle.fill").font(.px(size: 18, .bold)).foregroundStyle(color)
                // Wraps rather than drop "YOU" ("GLACIAL CRUSH ON YOU").
                Text(title).font(.px(size: 19, .heavy)).foregroundStyle(color).lineLimit(2).minimumScaleFactor(0.8)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 4)
                Text(monster.frozen ? "FROZEN" : TelegraphText.seconds(ms)).font(.px(size: 20, .heavy)).foregroundStyle(Palette.text)
                    .monospacedDigit()
            }
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(Color.black.opacity(0.5))
                            Capsule().fill(color).frame(width: geo.size.width * fraction)
                        }
                    }
                    .frame(height: 6)
                    Text(ability.counters).font(.px(.caption, .bold)).foregroundStyle(Palette.gold).lineLimit(2).minimumScaleFactor(0.7)
                    if let damage, damage > 0 {
                        Text("Uncountered: -\(NumberText.grouped(damage)) HP").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
                    }
                }
                interruptButton(pressing)
            }
        }
        .padding(10)
        .frame(maxWidth: .infinity)
        .background((flash ? color.opacity(0.28) : Palette.panel), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(color, lineWidth: 3))
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Warning: \(title), \(ms / 1000) seconds. Counters: \(ability.counters)")
    }

    /// The full warning in two short rows: the title, countdown and INTERRUPT; then the sweep, the counters and the hit.
    private func compactFull(ms: Int, color: Color, flash: Bool, pressing: Bool) -> some View {
        let fraction = monster.abilityWindupMs > 0 ? min(1, Double(ms) / Double(monster.abilityWindupMs)) : 0
        // The INTERRUPT button sits beside both rows, so the banner is no taller than the button.
        return HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Image(systemName: "exclamationmark.triangle.fill").font(.px(size: 14, .bold)).foregroundStyle(color)
                    Text(title).font(.px(size: 15, .heavy)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.6)
                    Spacer(minLength: 4)
                    Text(monster.frozen ? "FROZEN" : TelegraphText.seconds(ms)).font(.px(size: 16, .heavy)).foregroundStyle(Palette.text)
                        .monospacedDigit()
                }
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.black.opacity(0.5))
                        Capsule().fill(color).frame(width: geo.size.width * fraction)
                    }
                }
                .frame(height: 4)
                HStack(spacing: 6) {
                    Text(ability.counters).font(.px(.caption2, .bold)).foregroundStyle(Palette.gold).lineLimit(2).minimumScaleFactor(0.7)
                    Spacer(minLength: 4)
                    if let damage, damage > 0 {
                        Text("-\(NumberText.grouped(damage)) HP").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted).lineLimit(1)
                            .accessibilityLabel("Uncountered: \(NumberText.grouped(damage)) HP")
                    }
                }
            }
            interruptButton(pressing)
        }
        .padding(.horizontal, 8).padding(.vertical, 5)
        .frame(maxWidth: .infinity)
        .background((flash ? color.opacity(0.28) : Palette.panel), in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(color, lineWidth: 2.5))
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Warning: \(title), \(ms / 1000) seconds. Counters: \(ability.counters)")
    }

    private func line(ms: Int, color: Color, pressing: Bool) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "exclamationmark.triangle.fill").font(.px(size: 12, .bold)).foregroundStyle(color)
            // Up to two lines, so a long name ("GLACIAL CRUSH ON P2 BOT ROGUE") fits beside the button.
            Text("\(ability.name.uppercased()) ON \(targetLabel)").font(.px(size: 14, .bold)).foregroundStyle(color)
                .lineLimit(2).minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(monster.frozen ? "FROZEN" : TelegraphText.seconds(ms)).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
            interruptButton(pressing)
        }
        .padding(.horizontal, 10).padding(.vertical, 4)
        .frame(maxWidth: .infinity)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(color.opacity(0.6), lineWidth: 1.5))
    }

    @ViewBuilder
    private func interruptButton(_ pressing: Bool) -> some View {
        if !interruptReady {
            Text("INTERRUPT\nUSED").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                .accessibilityLabel("Interrupt used")
        } else if canAct {
            PixelButton("INTERRUPT", compact: true, tint: Palette.warn, action: onInterrupt)
                .scaleEffect(pressing ? 0.92 : 1)
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onButtonFrame($0) }
                .onDisappear { onButtonFrame(nil) }
                .accessibilityHint("Cancels \(ability.name). Once per run.")
        }
    }
}

/// The gold "BOSS" tag on the boss's tile.
struct BossTag: View {
    var body: some View {
        HStack(spacing: 3) {
            PixelCrown().frame(width: 14, height: 14)
            Text("BOSS").font(.px(size: 10, .heavy)).foregroundStyle(Palette.gold).lineLimit(1)
        }
        .fixedSize()
        .padding(.horizontal, 5).padding(.vertical, 2)
        .background(Palette.background.opacity(0.85), in: RoundedRectangle(cornerRadius: 4))
        .overlay(RoundedRectangle(cornerRadius: 4).stroke(Palette.gold, lineWidth: 1.5))
        .accessibilityHidden(true)
    }
}

/// "TARGET!" on the party card of the hero a charge is winding up on, so a teammate can Guard, Taunt or shield them.
struct TargetTag: View {
    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.25)) { context in
            let on = Int(context.date.timeIntervalSinceReferenceDate * 3) % 2 == 0
            Text("TARGET!").font(.px(size: 10, .heavy)).foregroundStyle(Palette.background)
                .padding(.horizontal, 6).padding(.vertical, 2)
                .background(on ? Palette.warn : Palette.gold, in: RoundedRectangle(cornerRadius: 4))
                .offset(y: -6)
        }
        .allowsHitTesting(false)
        .accessibilityLabel("Targeted")
    }
}

/// A 16 × 16 pixel crown (victory, the boss tag). Twin of Android's `PixelCrown`.
struct PixelCrown: View {
    static let rows = [
        "................",
        "................",
        "................",
        "..#....##....#..",
        "..##..####..##..",
        "..###.####.###..",
        "..############..",
        "..############..",
        "..##XX####XX##..",
        "..##XX####XX##..",
        "..############..",
        "..############..",
        "................",
        "................",
        "................",
        "................",
    ]

    var body: some View {
        Canvas { ctx, size in
            let cell = min(size.width, size.height) / 16
            for (y, row) in Self.rows.enumerated() {
                for (x, ch) in row.enumerated() where ch != "." {
                    let rect = CGRect(x: CGFloat(x) * cell, y: CGFloat(y) * cell, width: cell + 0.5, height: cell + 0.5)
                    ctx.fill(Path(rect), with: .color(ch == "#" ? Palette.gold : Palette.blood))
                }
            }
        }
        .shadow(color: .black, radius: 0, x: 1, y: 1)
        .accessibilityHidden(true)
    }
}

/// A row whose children share the width by weight (a boss tile is wider), top aligned. Like an HStack
/// with Compose's `Modifier.weight`.
struct WeightedRow: Layout {
    var spacing: CGFloat
    var weights: [CGFloat]

    private func widths(_ total: CGFloat, count: Int) -> [CGFloat] {
        let w = (0..<count).map { $0 < weights.count ? weights[$0] : 1 }
        let sum = max(w.reduce(0, +), 0.001)
        let free = max(0, total - spacing * CGFloat(max(0, count - 1)))
        return w.map { free * $0 / sum }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let total = proposal.width else {
            let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
            return CGSize(width: sizes.map(\.width).reduce(0, +) + spacing * CGFloat(max(0, subviews.count - 1)),
                          height: sizes.map(\.height).max() ?? 0)
        }
        let ws = widths(total, count: subviews.count)
        let height = zip(subviews, ws).map { $0.sizeThatFits(ProposedViewSize(width: $1, height: proposal.height)).height }.max() ?? 0
        return CGSize(width: total, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        for (view, w) in zip(subviews, widths(bounds.width, count: subviews.count)) {
            view.place(at: CGPoint(x: x, y: bounds.minY), anchor: .topLeading, proposal: ProposedViewSize(width: w, height: bounds.height))
            x += w + spacing
        }
    }
}
