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

    /// Wide but short: a phone on its side. The title row moves into a column (the join screen's left column, the
    /// fight's side column), screens split into two columns that each scroll, and the fight's side column puts you first.
    var short: Bool { wide && tight }

    var cardMinHeight: CGFloat { tight ? 92 : 120 }
    /// A phone on its side gets the shortest cards: the monster art above the hand needs every point.
    var cardMaxHeight: CGFloat { short ? 100 : (tight ? 116 : 140) }
    /// The right-hand column in the wide layout: you and the party.
    func sideWidth(_ size: CGSize) -> CGFloat { min(380, size.width * 0.34) }
}

/// Phase 4 player screen: join with the host's code (class + portrait), then cast cards at the
/// monster: drag a card up (or flick it), or tap a card and then the monster.
public struct PlayerView: View {
    @Bindable private var client: TableClient
    private let arena: ArenaClient
    /// The PvP Tournament's registration (the TOURNAMENT lobby).
    private let tournament: TournamentClient
    private let roster: CharacterRoster
    private let status: DittoStatus
    /// For the mesh graph (Ditto instance) and the player's place in presence metadata.
    private let bootstrap: DittoBootstrap?
    /// The spellbook: nil = closed; `.new` or an existing hero to edit.
    @State private var book: BookPage?
    /// System Configuration (the cog; also 5 taps on the title, and the BOT badge).
    /// The window's size, for System Configuration's sheet on a Mac (`ConfigLayout.sheetSize`).
    @State private var windowSize = CGSize(width: 1280, height: 800)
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
    @State private var showTutorial = false
    /// The top screen the player chose: every launch starts on the Main screen (`MainMenu`), never a saved choice.
    /// `screen` is what shows: play in progress (a test switch, bot mode) wins over the choice.
    /// `RR_ARENA` opens the Arena, `RR_TOURNEY` (register|create|solo|join:CODE) the Tournament lobby, for this launch.
    @State private var chosen: MainMenu.Screen = ProcessInfo.processInfo.environment["RR_ARENA"] != nil ? .arena
        : (TourneySwitch.phone(ProcessInfo.processInfo.environment["RR_TOURNEY"]) != nil ? .tournament : .menu)
    @State private var selected: UInt32?
    @State private var dragging: UInt32?
    /// Game sound: casts made from this screen (a drag compares before and after to hear a card spring back).
    @State private var cardSound = CardSoundCount()
    @State private var dragOffset: CGSize = .zero
    @State private var reviveHint = false
    /// Why a dropped card did nothing ("Heal: no teammate to help"), in the Message card until the next pick.
    @State private var dropReason: String?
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
    /// The monster panel (global): each monster's target is its column of it (`MonsterColumns`).
    @State private var monsterPanelFrame: CGRect = .zero
    /// Largest text size on the fight screen: its cards, gem, Message card and You card are fixed-shape game pieces, so
    /// accessibility sizes stop here (the menus keep the full range).
    static let fightTextCap = DynamicTypeSize.xxLarge
    /// The Message card's rows stop growing sooner: the card is always two rows tall, so at `fightTextCap` it took the
    /// monster panel's height (Adam about a third of his size on a 17e). Android's `MESSAGE_FONT_SCALE_MAX`.
    static let messageTextCap = DynamicTypeSize.xLarge
    // Bot mode: System Configuration's shortcut (5 taps on the title within 3 s), and where the hand cards, belt
    // potions, loot buttons and the catch bar are (global) so the bot's finger can act out its moves.
    @State private var titleTaps: [Date] = []
    @State private var cardFrames: [UInt32: CGRect] = [:]
    @State private var beltFrames: [UInt32: CGRect] = [:]
    @State private var lootFrames: [Int: CGRect] = [:]
    @State private var catchFrame: CGRect?
    @State private var interruptFrame: CGRect?
    @State private var continueFrame: CGRect?

    public init(client: TableClient, arena: ArenaClient, tournament: TournamentClient, roster: CharacterRoster, status: DittoStatus,
                bootstrap: DittoBootstrap? = nil) {
        self.client = client
        self.arena = arena
        self.tournament = tournament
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
                // The fight has its own one-line header (`roomHeader`: room, clock, score, ping, BOT, mesh, cog), so the
                // monsters get the height; the RUNE RAID title row stays on every other screen.
                if !atMenu && !fighting && !(layout.short && joining) { header }
                content(size: geo.size, layout: layout, tablet: Self.isTablet(geo))
                    // Fills the rest of the screen, top aligned, so the flexible monster art and the
                    // join panel's scroll view get all the spare height (a Spacer here would split it).
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            }
            // Less padding top and bottom on a short window: every point goes to the content.
            .padding(.horizontal, 16).padding(.vertical, layout.short ? 8 : 16)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            // Folding, unfolding or rotating mid-drag rebuilds the hand and cancels the drag
            // without an `onEnded`: drop the lifted card and stop aiming.
            .onChange(of: layout) { cancelDrag() }
            // The fight's game pieces stop growing at `fightTextCap` (title row included); menus keep the full range.
            .dynamicTypeSize(...(fighting ? Self.fightTextCap : .accessibility5))
            .overlay { botFingerLayer }
        }
        // Play in progress moved the screen (a launch switch, bot mode): that is now the choice, so LEAVE comes back to
        // that mode's lobby, not the Main screen.
        .onChange(of: screen) { _, now in chosen = now }
        // Game sound: the music for what shows (`MusicRule.player`; SETTINGS is a sheet over the page, which keeps it).
        .onChange(of: music, initial: true) { _, m in SoundPlayer.shared.music(m) }
        // A card that enters the Raid hand (not the first hand of a room).
        .onChange(of: client.raid?.hand ?? []) { old, new in
            guard !old.isEmpty else { return }
            for id in new where !old.contains(id) { SoundPlayer.shared.cue("ui.card.draw") }
        }
        // The fight: the charcoal gradient; the Arena (every phase) and the Tournament lobby (in its style): one flat
        // colour (user, 2026-11-23, as Android's ArenaBackgroundColor); every other screen keeps the dark violet.
        .background {
            if atMenu {
                #if os(macOS)
                // The tutorial covers the window. Remove the hidden animation until we return.
                if !showTutorial { MainMenuBackground() }
                #else
                MainMenuBackground()
                #endif
            } else if arenaMode || tournamentMode { ArenaBackground() } else if fighting { FightBackground() } else { Palette.background.ignoresSafeArea() }
        }
        .font(.px(.body)) // default for text without its own font
        .onGeometryChange(for: CGSize.self) { $0.size } action: { windowSize = $0 }
        #if os(macOS)
        .disabled(showTutorial)
        .accessibilityHidden(showTutorial)
        .overlay {
            if showTutorial { TutorialView { showTutorial = false } }
        }
        #else
        .configCover(isPresented: $showTutorial) { TutorialView { showTutorial = false } }
        #endif
        .configCover(isPresented: $showConfig) {
            PlayerConfigSheet(client: client, status: status, peer: networkPeer.peer, peerRole: networkPeer.role,
                              onStartBot: { startBot($0) },
                              onClearPlayers: { showConfig = false; clearPlayers() },
                              onOpenMesh: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showMesh = true } },
                              onOpenCodes: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showCodes = true } },
                              onOpenLeaderboard: { showConfig = false; Task { @MainActor in try? await Task.sleep(nanoseconds: 400_000_000); showBoard = true } },
                              back: back,
                              onClose: { showConfig = false })
                .configSheetChrome() // detents and the drag indicator: the iPhone's sheet only
                .presentationBackground(Palette.background)
                #if os(macOS)
                .frame(width: ConfigLayout.sheetSize(window: windowSize).width, height: ConfigLayout.sheetSize(window: windowSize).height)
                #endif
        }
        // A live tournament entry follows the selected hero (picked, edited, or none left after a delete or CLEAR PLAYERS).
        .onChange(of: roster.selected, initial: true) { _, hero in tournament.heroChanged(hero) }
        // Phase 4: this phone's tournament match connects only while the tournament screen shows.
        .onChange(of: tournamentMode, initial: true) { _, on in tournament.setScreenActive(on) }
        .onChange(of: presencePlace, initial: true) { _, place in
            bootstrap?.setPlace(place)
            #if os(iOS)
            // At a table (lobby, raid, Arena) the screen stays on: you may watch for a while without
            // touching it (waiting for the host, watching after you fall). Menus sleep as usual.
            UIApplication.shared.isIdleTimerDisabled = place != .menu
            #endif
        }
        .meshGraphCover(isPresented: $showMesh, ditto: bootstrap?.ditto, back: back)
        .statsCover(isPresented: $showCodes) { MyCodesView(status: status, heroId: roster.selectedID, back: back) { showCodes = false } }
        .statsCover(isPresented: $showBoard) { LeaderboardView(status: status, event: client.eventName, back: back) { showBoard = false } }
        #if os(iOS)
        .fullScreenCover(item: $book) { page in
            SpellbookView(roster: roster, catalog: client.catalog, editing: page.hero, back: back) { book = nil }
        }
        #else
        .sheet(item: $book) { page in
            SpellbookView(roster: roster, catalog: client.catalog, editing: page.hero, back: back) { book = nil }
                .frame(minWidth: 420, minHeight: 700)
        }
        #endif
    }

    /// What fills the screen under the header: the Arena, the battle, the lobby or the join panel.
    @ViewBuilder
    private func content(size: CGSize, layout: PlayerLayout, tablet: Bool) -> some View {
        if atMenu {
            MainMenuView(layout: layout, large: min(size.width, size.height) >= 600) { pick($0) }
        } else if arenaMode {
            ArenaView(arena: arena, table: client, layout: layout, tablet: tablet, hasHero: roster.selected != nil, status: status) {
                heroShelf
            }
        } else if tournamentMode {
            TournamentLobbyView(tournament: tournament, hero: roster.selected, table: client, layout: layout, tablet: tablet) { heroShelf }
        } else if connected, let results = client.results {
            if results.victory, let board = client.roomResults, board.lastRoom {
                // VICTORY: the boss room's results with the whole run's totals.
                roomResults(board, size: size, layout: layout) {
                    if let claim = client.lastRunClaim { ClaimCodeCard(claim: claim, status: status, compact: layout.tight) }
                    Text("Waiting for the host to start the next raid…").font(.px(.callout)).foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center)
                    PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true) { client.leave() }
                }
            } else if layout.short, client.lastRunClaim != nil {
                // A phone on its side: the outcome on the left, the prize code on the right, each scrolling.
                ResultsPanel(results: results, claim: client.lastRunClaim, status: status, compact: true, twoColumns: true) { client.leave() }
            } else {
                ScrollView {
                    ResultsPanel(results: results, claim: client.lastRunClaim, status: status, compact: layout.tight) { client.leave() }
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        } else if connected, inRoom, let board = client.roomResults {
            roomResults(board, size: size, layout: layout) { EmptyView() }
        } else if connected, client.raid?.monsterWireID != nil || client.roomIndex != nil {
            battle(size: size, layout: layout)
        } else if connected, case .connected = client.phase {
            LobbyView(client: client, host: hostPeer, wide: layout.wide) { client.leave() }
        } else if layout.short {
            // A phone on its side: two columns that each scroll. The header and the host card on the left (the
            // keyboard shrinks the screen and the CODE field scrolls into view), your heroes on the right.
            HStack(alignment: .top, spacing: 16) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        header
                        hostCard
                    }
                    .padding(.bottom, 12)
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(maxWidth: .infinity)
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        heroShelf
                        if connected { Text("Waiting for the host to start the room…").foregroundStyle(Palette.muted).font(.px(.callout)) }
                    }
                    .padding(.bottom, 12)
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(maxWidth: .infinity)
            }
        } else {
            // Scrolls when the screen is short (closed foldable, phone in landscape).
            // The host card and the heroes scroll together (the keyboard shrinks the scroll; the CODE field stays in view).
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    joinPanel
                }
                .padding(.bottom, 12)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }

    /// The room results between rooms (and VICTORY after the boss): your row highlighted, your rank per column,
    /// CONTINUE (dead heroes too). After a Treasure room, the TREASURE row: tap a potion to put it in your belt. Cards,
    /// belt potions and Interrupt are gone until the next room; a heal catch already on its way can still be caught in
    /// the strip at the bottom (it covers nothing you need here).
    private func roomResults<Footer: View>(_ board: RoomResultsBoard, size: CGSize, layout: PlayerLayout, @ViewBuilder footer: @escaping () -> Footer) -> some View {
        let offer: ContinueOffer = client.canContinue ? .live : (client.continueWaiting ? .waiting : .none)
        let treasure = treasureShelf(board)
        return Group {
            if layout.short {
                // A phone on its side: the table on the left, CONTINUE (or the prize code) on the right, each
                // scrolling, instead of one panel in a strip under the title row.
                RoomResultsPanel(board: board, mySlot: client.mySlot, compact: true, split: true,
                                 sideWidth: layout.sideWidth(size), treasure: treasure, offer: offer,
                                 onContinue: { client.continueRoom() }, onContinueFrame: { continueFrame = $0 }, footer: footer)
            } else {
                ScrollView {
                    RoomResultsPanel(board: board, mySlot: client.mySlot, compact: layout.tight, treasure: treasure, offer: offer,
                                     onContinue: { client.continueRoom() }, onContinueFrame: { continueFrame = $0 }, footer: footer)
                        .frame(maxWidth: 640)
                        .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
        .overlay(alignment: .bottom) {
            if let pending = client.pendingCatch {
                CatchOverlay(pending: pending, from: client.playerName(slot: pending.fromSlot).uppercased(),
                             hint: client.catalog?.healCatchText ?? "TAP OR SWIPE UP", compact: layout.tight) { success, accuracy in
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

    /// A Treasure room's potions on its results screen (`raid.treasure`), or nil after any other room. A taken potion
    /// stays, greyed and labelled "YOU" or with its taker's name, so your claim shows; the header shows your belt.
    /// FULL when your belt is full; dimmed while you're down. Each untaken potion's frame goes to the bot's finger.
    private func treasureShelf(_ board: RoomResultsBoard) -> TreasureShelf? {
        guard board.kind == .treasure, !board.lastRoom else { return nil }
        let raid = client.raid ?? PlayerRaidView()
        let catalog = client.catalog
        let slots = catalog?.beltSlots ?? 2
        return TreasureShelf(potions: raid.treasure.map { l in
                                 let taker = l.takenBySlot.flatMap { s in raid.heroes.first { $0.slot == s } }
                                 let label = TreasureLabel.taker(claimed: l.claimed, takerSlot: l.takenBySlot, mySlot: client.mySlot,
                                                                 takerName: taker?.name,
                                                                 takerClass: taker.map { RaidCatalog.className($0.classID, in: catalog) })
                                 return TreasureShelf.Potion(id: l.lootID, itemWireID: l.itemID, name: catalog?.lootNames[l.itemID] ?? "Potion", takenBy: label,
                                                             mine: TreasureLabel.mine(claimed: l.claimed, takerSlot: l.takenBySlot, mySlot: client.mySlot))
                             },
                             // A phone that rejoins during the results gets them before the first State: no potions yet.
                             stateArrived: client.raid != nil,
                             full: TreasureLabel.full(beltCount: raid.belt.count, beltSlots: slots),
                             belt: (raid.belt.count, slots),
                             disabled: client.me?.down != false,
                             onClaim: { client.claimLoot($0) },
                             onFrame: { id, frame in lootFrames[id] = frame })
    }

    /// A drag that ended without `onEnded` (the hand was rebuilt): put the card back, stop aiming.
    private func cancelDrag() {
        guard dragging != nil else { return }
        dragging = nil
        dragOffset = .zero
        client.endAim()
    }

    // MARK: Pieces

    /// A lobby's header: the way back to the Main screen (an idle lobby only), the brand (5 taps: System
    /// Configuration, the test shortcut) and the mode ("RAID · WITH A HOST"), then the BOT badge, the ping and LEAVE.
    /// Settings and the Presence Viewer are on the Main screen only.
    private var inTourneyDuel: Bool {
        let match = tournament.matchClient
        return match.running && (match.isLive || match.countdownUntil != nil)
    }

    private var header: some View {
        HStack(spacing: 8) {
            // Phase 4: no way back while my tournament match counts down or is live (going back would stop it).
            if MainMenu.canGoBack(screen: screen, seated: seated, inMatch: inMatch, inTourneyDuel: inTourneyDuel) {
                // Still looking for the table or connecting: going back gives that up.
                // Phase 5: watching, Back stops watching and shows the ladder (Decision 7: never blocked).
                // The standard back button (2026-12-17, as the Cocos player): "‹ MENU"; while watching "‹ TOURNAMENT",
                // which stops watching (VoiceOver: the shared "Stop watching" words).
                let watching = tournamentMode && tournament.watching
                BackButton(place: watching ? .tournament : .menu, spoken: watching ? tournament.text?.stopWatchingLabel : nil) {
                    if tournamentMode, tournament.watching { tournament.stopWatching(); return }
                    if atTable { client.leave() }; chosen = .menu
                }
            }
            GameBrand()
                .fixedSize()
                .onTapGesture { titleTapped() }
            if let mode = screen.header {
                // Wraps rather than truncates beside the back button at large text (up to 4 lines), as on the Cocos player.
                Text(mode).font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                    .lineLimit(4).minimumScaleFactor(0.7)
                    .fixedSize(horizontal: false, vertical: true)
                    .layoutPriority(1)
                    .accessibilityAddTraits(.isHeader)
            }
            if let bot = client.bot { BotBadge(level: bot.level) { showConfig = true } }
            Spacer(minLength: 0)
            if arenaMode, let o = arena.opponent, let peer = arena.hub?.state.peers.first(where: { $0.peerKey == o.peerKey }) {
                Text(peer.rttMs.map { "\($0) ms" } ?? "—").font(.px(.caption)).foregroundStyle(Palette.muted)
            } else if let peer = hostPeer, inRoom {
                // In a room only: the lobby's connection panel already shows the ping.
                Text(peer.rttMs.map { "\($0) ms" } ?? "—").font(.px(.caption)).foregroundStyle(Palette.muted)
            }
            if inLobby {
                PixelButton("LEAVE", compact: true, tint: Color(red: 1, green: 0.45, blue: 0.4)) { client.leave() }
                    .accessibilityLabel("Leave the lobby")
            }
        }
    }

    /// A Main screen button.
    private func pick(_ item: MainMenu.Item) {
        switch item {
        case .tutorial: showTutorial = true
        case .raid: chosen = .raid
        case .arena: chosen = .arena
        case .tournament: chosen = .tournament
        case .leaderboards: showBoard = true
        case .settings: showConfig = true
        case .presence: showMesh = true
        }
    }

    private var joinPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            hostCard
            heroShelf
            if connected { Text("Waiting for the host to start the room…").foregroundStyle(Palette.muted).font(.px(.callout)) }
        }
    }

    /// The host card: the CODE field (the 4 letters on the host's screen) and JOIN, the status line and any error.
    /// The heroes go under it (or beside it on a phone on its side).
    private var hostCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("HOST").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
            HStack {
                TextField("CODE", text: $client.code)
                    .font(.px(size: 32, .heavy))
                    .foregroundStyle(Palette.gold)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.characters)
                    #endif
                    .onSubmit { client.join() }
                    .accessibilityLabel("Host code")
                PixelButton("JOIN", compact: true) { client.join() }
                    .disabled(client.code.count != 4 || !status.started || roster.selected == nil)
            }
            Text(phaseText).foregroundStyle(connected ? Palette.ok : Palette.text).font(.px(.callout))
            if let error = client.error ?? status.error {
                Text(error).foregroundStyle(Palette.warn).font(.px(.callout))
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.muted.opacity(0.35), lineWidth: 1.5))
    }

    /// The fight, as a game screen (`FightSection`): one column on a phone in portrait (and a closed foldable), top to
    /// bottom Header · Message · Monsters · Party · Cards · Belt · You, so drags to the monsters, a teammate or yourself
    /// stay short. When wide, two columns: the monsters in their room on the left; Message, Party, Cards, Belt and You on
    /// the right. The party shows only the others; solo has no party row.
    @ViewBuilder
    private func battle(size: CGSize, layout: PlayerLayout) -> some View {
        let raid = client.raid ?? PlayerRaidView()
        let others = client.teammates.count
        if layout.wide {
            HStack(alignment: .top, spacing: 16) {
                VStack(alignment: .leading, spacing: 8) {
                    roomHeader(raid)
                    ForEach(FightSection.shown(FightSection.wideLeft, others: others), id: \.self) { s in
                        fightSection(s, raid: raid, size: size, layout: layout)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(FightSection.shown(FightSection.wideRight, others: others), id: \.self) { s in
                        // The hand, belt and you sit at the bottom of the column, under the message and the party.
                        if s == .cards { Spacer(minLength: 0) }
                        // A phone on its side: the belt and you share a row (in that order), so the hand keeps its height.
                        if layout.short && s == .belt {
                            HStack(alignment: .center, spacing: 8) {
                                fightSection(.belt, raid: raid, size: size, layout: layout).fixedSize()
                                fightSection(.you, raid: raid, size: size, layout: layout)
                            }
                        } else if !(layout.short && s == .you) {
                            fightSection(s, raid: raid, size: size, layout: layout)
                        }
                    }
                }
                .frame(width: fightSideWidth(size, layout: layout), alignment: .top)
                .frame(maxHeight: .infinity, alignment: .top)
                .zIndex(1) // a card dragged to the monsters passes over them, not under
            }
        } else {
            VStack(alignment: .leading, spacing: 8) {
                ForEach(FightSection.shown(FightSection.portrait, others: others), id: \.self) { s in
                    fightSection(s, raid: raid, size: size, layout: layout)
                }
            }
        }
    }

    /// The fight's right-hand column when wide: wider than the results' side column (`PlayerLayout.sideWidth`), since it
    /// holds the hand of four cards.
    private func fightSideWidth(_ size: CGSize, layout: PlayerLayout) -> CGFloat {
        // A phone on its side also fits the belt and you side by side under the hand.
        return min(460, max(layout.sideWidth(size), size.width * (layout.short ? 0.5 : 0.46)))
    }

    /// One section of the fight screen.
    @ViewBuilder
    private func fightSection(_ section: FightSection, raid: PlayerRaidView, size: CGSize, layout: PlayerLayout) -> some View {
        let catalog = client.catalog
        let selectedCard = selected.flatMap { catalog?.card($0) }
        switch section {
        case .header: roomHeader(raid)
        case .message: messageCard(raid, selectedCard: selectedCard, layout: layout)
        case .monsters:
            monsterPanel(raid, catalog: catalog, selectedCard: selectedCard, layout: layout, size: size)
        case .party: party(raid, selectedCard: selectedCard, layout: layout, size: size)
        case .cards: hand(raid, catalog: catalog, size: size, layout: layout)
        case .belt: belt(raid, catalog: catalog, compact: layout.short)
        case .you: youCard(raid, catalog: catalog, selectedCard: selectedCard, layout: layout)
        }
    }

    /// The fight's one-line header (2026-11-22, the user: "make the header and icons smaller so the monsters can be
    /// bigger"): the room label ("ROOM 2/3 · ELITE · NORMAL"; "BOSS · ROOM 1/1 · DITTO OFFICE"), the room clock (or
    /// ENRAGED!) and the score, then the ping and the BOT badge. Settings and the Presence Viewer are on the Main screen
    /// only. The room label shrinks first. The brand isn't shown in a fight: 5 taps on the room label open System
    /// Configuration (the title's secret, for test runs).
    private func roomHeader(_ raid: PlayerRaidView) -> some View {
        let room = "ROOM \((client.roomIndex ?? 0) + 1)" + (client.roomCount > 0 ? "/\(client.roomCount)" : "")
        let kind = client.roomKind
        let title = (kind == .boss ? "BOSS · " + room : room + (kind == .normal ? "" : " · " + kind.rawValue.uppercased()))
            + (Stats.RunLabel.header(specialRun: client.specialRun, difficulty: client.difficulty?.title).map { " · " + $0 } ?? "")
        return HStack(spacing: 6) {
            Text(title)
                .font(.px(.caption, .bold)).foregroundStyle(kind == .boss ? Palette.gold : (kind == .elite ? Palette.warn : Palette.muted))
                .lineLimit(1).minimumScaleFactor(0.5).truncationMode(.middle)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture { titleTapped() }
            RoomClock(raid: raid).fixedSize()
            Text("SCORE \(NumberText.grouped(raid.score))").font(.px(.caption, .bold)).foregroundStyle(Palette.gold).lineLimit(1).fixedSize()
            if let peer = hostPeer {
                Text(peer.rttMs.map { "\($0) ms" } ?? "—").font(.px(.caption2)).foregroundStyle(Palette.muted).lineLimit(1).fixedSize()
            }
            if let bot = client.bot { BotBadge(level: bot.level, compact: true) { showConfig = true } }
        }
    }

    /// 5 taps within 3 s on the RUNE RAID title (or, in a fight, the room label) open System Configuration.
    private func titleTapped() {
        let now = Date()
        titleTaps = (titleTaps + [now]).filter { now.timeIntervalSince($0) <= 3 }
        if titleTaps.count >= 5 { titleTaps = []; showConfig = true }
    }

    /// The room's telegraph (`raid.telegraph`) and its ability, if one is winding up.
    private func telegraphAbility(_ raid: PlayerRaidView) -> (PlayerMonster, RaidAbility)? {
        guard let m = raid.telegraph, let ability = client.catalog?.abilities[m.ability] else { return nil }
        return (m, ability)
    }

    /// The Message card: a framed card above the monsters. Every fight message lives here, never over the cards, belt
    /// or You card. Up to two rows, most urgent first (`FightMessage.rows`): the room's warning (with its countdown,
    /// counters and the INTERRUPT button); a heal catch ("HEAL FROM MIRA" and its timing bar); the latest other message
    /// (ROOM CLEARED, dead or down, why a drop did nothing, what to do with the pick, your last cast or the last hit on
    /// you). With nothing to say it teaches how to play. The card is always two rows tall, so it never changes height
    /// during a fight. While a heal catch is up the whole card is the tap / swipe-up target (the
    /// INTERRUPT button keeps its own taps).
    private func messageCard(_ raid: PlayerRaidView, selectedCard: RaidCard?, layout: PlayerLayout) -> some View {
        let warning = telegraphAbility(raid)
        let pending = client.pendingCatch
        let hasOther = otherMessage(raid, selectedCard: selectedCard)
        let rows = FightMessage.rows(warning: warning != nil, healCatch: pending != nil, other: hasOther)
        let accent: Color = warning.map { m, a in
            m.frozen ? RaidElement.ice.color : (a.kind == .heal ? Palette.ok : (a.signature ? Palette.gold : Palette.warn))
        } ?? (pending != nil ? Palette.ok : Color(red: 0.88, green: 0.63, blue: 0.23))
        return MessageCardShell(accent: accent) {
            if rows.isEmpty {
                // Nothing to say: the idle hint may use both lines.
                Text(hint(for: nil)).font(.px(.callout)).foregroundStyle(Palette.muted)
                    .lineLimit(2).minimumScaleFactor(0.6)
                    .modifier(ScaledHeight(base: Self.firstRowHeight + 2 + Self.secondRowHeight))
            }
            ForEach(Array(rows.enumerated()), id: \.element) { i, row in
                let first = i == 0
                Group {
                    switch row {
                    case .warning:
                        telegraphBanner(raid)
                    case .healCatch:
                        if let pending {
                            HealCatchRow(pending: pending, from: client.playerName(slot: pending.fromSlot),
                                         hint: client.catalog?.healCatchText ?? "TAP OR SWIPE UP") { success, accuracy in
                                client.answerCatch(success: success, accuracy: accuracy)
                            }
                        }
                    case .other:
                        otherRow(raid, selectedCard: selectedCard, oneLine: true)
                    }
                }
                // The warning's INTERRUPT button may sit a little closer to the frame's sides.
                .padding(.horizontal, row == .warning ? -4 : 0)
                .modifier(ScaledHeight(base: first ? Self.firstRowHeight : Self.secondRowHeight))
            }
            // Always two rows tall (the user: "hard set at 2 lines"): an empty second row keeps the card, and the
            // monster panel under it, from growing and shrinking as warnings and heal catches come and go.
            if rows.count < 2 {
                Color.clear.frame(maxWidth: .infinity).modifier(ScaledHeight(base: Self.secondRowHeight))
            }
        }
        // The frame and its insets: `MessageCardShell`, shared with the Arena.
        .contentShape(Rectangle())
        // A heal catch: tap or swipe up anywhere on the card (`HealCatch`: same timing, grading and accuracy).
        .onTapGesture { catchNow() }
        .gesture(DragGesture(minimumDistance: 20).onEnded { v in if v.translation.height < -30 { catchNow() } })
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { if fighting { catchFrame = $0 } }
        .messageCardFinish()
    }

    /// The pending heal catch answered now (a tap or swipe up on the Message card); nothing pending, nothing happens.
    private func catchNow() {
        guard let pending = client.pendingCatch else { return }
        HealCatch.resolve(HealCatch.progress(pending, at: Date())) { success, accuracy in
            client.answerCatch(success: success, accuracy: accuracy)
        }
    }

    /// The Message card is exactly two text lines (the user, 2026-11-22; `FightMessage.Layout`, about 62 pt with the
    /// frame): the first line (a one-line warning with its INTERRUPT button, which reaches 4 pt into the frame's lip so
    /// it is 32 pt tall), then the second. At the default text size; `ScaledHeight` grows them with the text (capped
    /// at `messageTextCap`).
    static let firstRowHeight = CGFloat(FightMessage.Layout.firstLine)
    static let secondRowHeight = CGFloat(FightMessage.Layout.secondLine)

    /// Something for the "other" row besides the idle hint.
    private func otherMessage(_ raid: PlayerRaidView, selectedCard: RaidCard?) -> Bool {
        raid.cleared || client.me?.down == true || dropReason != nil || selectedCard != nil || selectedBeltSlot != nil || reviveHint
            || client.lastHurt != nil || client.lastResult != nil
    }

    /// The latest other message: ROOM CLEARED; dead or down; why a drop did nothing; what to do with the pick; your last
    /// cast and the last hit on you (`oneLine`: as a second row, only whichever came last); else how to play.
    @ViewBuilder
    private func otherRow(_ raid: PlayerRaidView, selectedCard: RaidCard?, oneLine: Bool) -> some View {
        let lines = oneLine ? 1 : 2
        if raid.cleared {
            Text("ROOM CLEARED").font(.px(.callout, .bold)).foregroundStyle(Palette.ok).lineLimit(1)
        } else if client.me?.life == .dead {
            Text("YOU DIED · YOUR PARTY FIGHTS ON").font(.px(.callout, .bold)).foregroundStyle(Palette.blood)
                .lineLimit(lines).minimumScaleFactor(0.6)
        } else if let me = client.me, me.life == .unconscious {
            Text("YOU'RE DOWN · \(Int((Double(me.downMs) / 1000).rounded(.up))) S FOR A TEAMMATE TO SAVE YOU")
                .font(.px(.callout, .bold)).foregroundStyle(Palette.blood)
                .lineLimit(lines).minimumScaleFactor(0.6)
        } else if let dropReason, selectedCard == nil, selectedBeltSlot == nil {
            Text(dropReason).font(.px(.callout, .bold)).foregroundStyle(Palette.warn)
                .lineLimit(lines).minimumScaleFactor(0.6)
        } else if selectedCard != nil || selectedBeltSlot != nil || reviveHint {
            Text(selectedBeltSlot.flatMap { b in raid.belt.indices.contains(b) ? raid.belt[b] : nil }
                    .map { "\(client.catalog?.lootNames[$0] ?? "Potion"): tap a party card or YOU" } ?? hint(for: selectedCard))
                .font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                .lineLimit(lines).minimumScaleFactor(0.6)
        } else if client.lastHurt != nil || client.lastResult != nil {
            VStack(alignment: .leading, spacing: 2) { feedback(latestOnly: oneLine) }
                .lineLimit(1).minimumScaleFactor(0.6)
        } else {
            Text(hint(for: nil)).font(.px(.callout)).foregroundStyle(Palette.muted)
                .lineLimit(lines).minimumScaleFactor(0.7)
        }
    }

    /// The room's warning in the Message card: the full (compact) warning when it's on you (a slam: everyone), a line
    /// when it's on a teammate; both carry the INTERRUPT button while your Interrupt is unused.
    @ViewBuilder
    private func telegraphBanner(_ raid: PlayerRaidView) -> some View {
        if let (m, ability) = telegraphAbility(raid) {
            // A slam hits everyone; a charge warns in full only on the phone it's aimed at. A heal (the monster healing
            // itself) concerns everyone: every phone gets the full warning, with no hit.
            let onMe = ability.kind == .slam || ability.kind == .heal || (m.abilityTarget != nil && m.abilityTarget == client.mySlot)
            let target = m.abilityTarget.flatMap { slot in raid.heroes.first { $0.slot == slot } }
            let alert = client.lastTargeted.flatMap { $0.monsterIndex == m.index ? $0 : nil }
            TelegraphBanner(monster: m, raid: raid, ability: ability, onMe: onMe,
                            targetLabel: target.map { heroLabel($0) } ?? "A HERO",
                            damage: onMe ? alert?.damage : nil,
                            // Off while a tap is in flight (InterruptGate): a double tap sends one Cast.
                            interruptReady: raid.interruptReady && !client.interruptPending, canAct: client.me?.down == false,
                            oneLine: true, bare: true,
                            pressed: { date in botGesture(now: BotClock.ms(at: date))?.kind == .interrupt },
                            onInterrupt: { client.interrupt(monster: m.index) },
                            onButtonFrame: { interruptFrame = $0 })
        }
    }

    /// "MIRA" (a teammate's hero name, else their class) or "YOU", for warnings; never "P<n>".
    private func heroLabel(_ h: PlayerHero) -> String {
        h.slot == client.mySlot ? "YOU" : client.playerName(slot: h.slot).uppercased()
    }

    /// The monsters standing in their room: the room's background art (the host's, by wing), the monsters larger at the
    /// bottom (their feet on the floor) with their names, HP and status on a dark strip above them, as on the host. It
    /// takes the spare height (it gives up height first on small screens), and all of the wide layout's left column.
    private func monsterPanel(_ raid: PlayerRaidView, catalog: RaidCatalog?, selectedCard: RaidCard?, layout: PlayerLayout, size: CGSize) -> some View {
        let office = client.roomWing == "office_cubes" && raid.monsters.count == 1
        return MonsterList(raid: raid, catalog: catalog, isWarrior: client.classID == "warrior", mySlot: client.mySlot,
                    armed: selectedCard?.usesMonsterAim == true,
                    // One column: up to 240 pt on a phone, more on a tall window (an iPad in portrait).
                    artMax: layout.wide ? .infinity : max(240, size.height * 0.3),
                    onBackdrop: true, office: office,
                    pops: client.pops,
                    onFrame: { index, frame in monsterFrames[index] = frame },
                    onRowFrame: { monsterRow = $0 }) { index in
            if let card = selectedCard, card.isAttack { castCard(card, monster: index); selected = nil }
        }
        // No bottom padding: the monsters' feet stand on the panel's bottom edge, the room's floor.
        .padding(.horizontal, office ? 0 : 6).padding(.top, office ? 0 : 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
        .background { if office { Palette.panel } else { RoomBackdropView(wing: client.roomWing) } }
        .clipped()
        // A tap anywhere in a monster's column of the panel (above its art too) aims the picked attack at it.
        .contentShape(Rectangle())
        .onTapGesture(coordinateSpace: .global) { p in
            if let card = selectedCard, card.isAttack, let i = monsterUnder(p, raid: raid) { castCard(card, monster: i); selected = nil }
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { monsterPanelFrame = $0 }
        .overlay(Rectangle().strokeBorder(Color(red: 0.42, green: 0.29, blue: 0.16), lineWidth: 3))
        .overlay(Rectangle().strokeBorder(Color.black, lineWidth: 1))
    }

    /// The other players (you have the You card): one row, or a grid in the wide layout's side column. Tap one to play
    /// the picked card or potion on them.
    private func party(_ raid: PlayerRaidView, selectedCard: RaidCard?, layout: PlayerLayout, size: CGSize) -> some View {
        // One column: the larger frames on normal portrait phones, compact on short windows (`FightSection.compactParty`;
        // potions never lie on the floor during a fight now: they come with a Treasure room's results); the monster
        // panel gives up the height. The side column: larger only for one or two others. A phone on its side keeps them
        // in one row.
        PartyStrip(heroes: client.teammates, mySlot: client.mySlot, catalog: client.catalog,
                   compact: layout.wide ? (layout.tight || client.teammates.count > 2)
                       : FightSection.compactParty(height: size.height, tight: layout.tight, lootOnFloor: false),
                   columns: layout.wide && !layout.short ? 2 : nil, pops: client.pops,
                   targetSlot: chargeTarget(raid),
                   armed: FightArm.party(potionHeld: selectedBeltSlot != nil || draggingBelt != nil,
                                         cardTarget: (selectedCard ?? dragging.flatMap { client.catalog?.card($0) })?.target.rawValue),
                   onFrame: { slot, frame in heroFrames[slot] = frame }) { slot in
            tapHero(slot, raid: raid, selectedCard: selectedCard)
        }
    }

    /// The hero a charge is winding up on (their card, or the You card, gets a TARGET! tag).
    private func chargeTarget(_ raid: PlayerRaidView) -> Int? {
        raid.telegraph.flatMap { m in client.catalog?.abilities[m.ability]?.kind == .charge ? m.abilityTarget : nil }
    }

    /// A party card or the You card tapped: the picked potion or card goes on them.
    private func tapHero(_ slot: Int, raid: PlayerRaidView, selectedCard: RaidCard?) {
        if let b = selectedBeltSlot, b < raid.belt.count {
            client.useItem(raid.belt[b], heroSlot: slot)
            selectedBeltSlot = nil
            return
        }
        guard let card = selectedCard, !card.isAttack else { return }
        // Only cards that go on yourself (`FightSection.canDropOnYou`) are played on the You card.
        if slot == client.mySlot, !FightSection.canDropOnYou(target: card.target.rawValue) { return }
        castCard(card, heroSlot: slot == client.mySlot ? nil : slot)
        selected = nil
    }

    /// Your last cast and the last hit you took (the Message card, when nothing more urgent shows). `latestOnly`: just
    /// whichever came last (`FeedbackLine`), for a one-line second row.
    @ViewBuilder
    private func feedback(latestOnly: Bool = false) -> some View {
        let latest = client.latestFeedback
        if let result = client.lastResult, !latestOnly || latest == .cast {
            Text(result.text)
                .font(result.combo ? .px(.title3, .bold) : .px(.callout, .bold))
                .foregroundStyle(result.combo ? RaidElement.ice.color : (result.good ? Palette.gold : Palette.warn))
                .id(result.id)
                .transition(.opacity)
        }
        if let hurt = client.lastHurt, !latestOnly || latest == .hurt {
            Text(hurt.text).font(.px(.callout, .bold))
                .foregroundStyle(hurt.protected ? RaidElement.holy.color : Palette.warn)
                .id("hurt\(hurt.id)")
        }
    }

    /// You: your HP and power in the You card, the drop target for cards that go on yourself and for potions.
    @ViewBuilder
    private func youCard(_ raid: PlayerRaidView, catalog: RaidCatalog?, selectedCard: RaidCard?, layout: PlayerLayout) -> some View {
        if let me = client.me {
            let dragged = dragging.flatMap { catalog?.card($0) }
            let myClass = catalog?.heroClass(client.classID)
            // A picked card and a dragged one each light it (FightArm).
            let potion = selectedBeltSlot != nil || draggingBelt != nil
            YouCard(hero: me, armed: FightArm.you(potionHeld: potion, cardTarget: selectedCard?.target.rawValue)
                        || FightArm.you(potionHeld: false, cardTarget: dragged?.target.rawValue),
                    targeted: chargeTarget(raid) == me.slot, compact: layout.tight, pops: client.pops) {
                HPBarView(hp: me.hp, maxHp: me.maxHp, downMs: me.downMs, compact: true)
                TimelineView(.periodic(from: .now, by: 0.1)) { context in
                    // "+6" for a moment when a room starts after the results (balance `raid.betweenRoomPower`).
                    let refill = client.powerRefill.flatMap { context.date.timeIntervalSince($0.at) < 2.5 ? $0.amount : nil }
                    PowerBarView(value: client.predictedPower(at: context.date), max: catalog?.powerMax ?? 10,
                                 name: myClass?.powerName ?? "Power", color: myClass?.powerColor ?? .orange, compact: true, refill: refill)
                }
            }
            // The You card is your drop target: dragged cards and potions find it like a party card (`heroUnder`).
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { heroFrames[me.slot] = $0 }
            .onTapGesture { tapHero(me.slot, raid: raid, selectedCard: selectedCard) }
            .accessibilityElement(children: .combine)
            .accessibilityLabel("You, \(me.life == .up ? "\(NumberText.grouped(me.hp)) of \(NumberText.grouped(me.maxHp)) HP" : (me.life == .dead ? "dead" : "knocked down"))")
            .accessibilityValue(me.protectionDescription)
            .accessibilityAddTraits(.isButton)
            .accessibilityHint("Tap a card that goes on yourself, then this, to play it on you")
        }
    }

    /// Your hand, a row of 4 trading cards (the heal catch is in the Message card). Dead: "You died" (watch or leave) instead.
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
        // Room for the gem above the cards and the tag under them, and for a lifted card.
        .padding(.top, 6).padding(.bottom, 4).padding(.horizontal, 4)
        // Cards keep a card's shape on wide windows (`PlayingCard.maxWidth`): the row is centred.
        .frame(maxWidth: .infinity)
        .animation(.easeOut(duration: 0.2), value: raid.hand)
        .disabled(client.me?.down == true)
        .opacity(client.me?.down == true ? 0.4 : 1)
    }

    /// Your belt: potions you grabbed, to use on anyone (tap one, then a party card or YOU, or drag it there).
    @ViewBuilder
    private func belt(_ raid: PlayerRaidView, catalog: RaidCatalog?, compact: Bool = false) -> some View {
        let slot = compact ? BeltPotion.compactSize : BeltPotion.size
        if client.me?.life != .dead {
            HStack(spacing: 6) {
                // A phone on its side: smaller slots and no label, beside the You card.
                if !compact { Text("BELT").font(.px(.caption, .bold)).foregroundStyle(Palette.muted) }
                ForEach(0..<(catalog?.beltSlots ?? 2), id: \.self) { i in
                    if i < raid.belt.count {
                        BeltPotion(name: catalog?.lootNames[raid.belt[i]] ?? "Potion", itemWireID: raid.belt[i],
                                   selected: selectedBeltSlot == i, size: slot)
                            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { beltFrames[raid.belt[i]] = $0 }
                            .offset(draggingBelt == i ? beltOffset : .zero)
                            .zIndex(draggingBelt == i ? 2 : 0)
                            .onTapGesture { selectedBeltSlot = selectedBeltSlot == i ? nil : i; selected = nil }
                            .gesture(
                                DragGesture(minimumDistance: 8, coordinateSpace: .global)
                                    .onChanged { v in draggingBelt = i; beltOffset = v.translation }
                                    .onEnded { v in
                                        // A party card or the You card.
                                        if let hero = heroUnder(v.location, raid: raid) { client.useItem(raid.belt[i], heroSlot: hero.slot) }
                                        withAnimation(.spring(duration: 0.2)) { beltOffset = .zero; draggingBelt = nil }
                                    }
                            )
                            .accessibilityAction(named: "Use on yourself") { client.useItem(raid.belt[i], heroSlot: nil) }
                    } else {
                        FramePanel("button_frame", pixelScale: 0.3)
                            .opacity(0.4)
                            .frame(width: slot.width, height: slot.height)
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
                    PlayingCard(card: card, affordable: Double(card.cost) <= client.predictedPower(at: context.date) + 0.001,
                             lifted: selected == id || dragging == id || (g.map { BotFinger.pressing($0, now: now) } ?? false),
                             glowMatch: card.element != nil && raid.monsters.contains { $0.alive && $0.glow == card.element },
                             comboHint: raid.frozen && card.element == .physical && card.isAttack,
                             minHeight: layout.cardMinHeight, maxHeight: layout.cardMaxHeight)
                        .offset(botDrag ?? (dragging == id ? dragOffset : .zero))
                }
                // The card's place in the hand (outside the offset, so a drag doesn't move it).
                .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { cardFrames[id] = $0 }
                .zIndex(dragging == id || botGesture(now: BotClock.nowMs())?.wireID == id ? 1 : 0)
                .onTapGesture {
                    dropReason = nil
                    if card.name == "Revive", !client.teammates.contains(where: \.down) {
                        reviveHint = true
                        selected = nil
                    } else {
                        reviveHint = false
                        selected = selected == id ? nil : id
                        if selected == id { SoundPlayer.shared.cue("ui.card.pickup") }
                    }
                }
                .gesture(
                    DragGesture(minimumDistance: 8, coordinateSpace: .global)
                        .onChanged { value in
                            dropReason = nil
                            if dragging != id {
                                SoundPlayer.shared.cue("ui.card.pickup")
                                SoundPlayer.shared.cue("ui.card.drag")
                                cardSound.dragStart = cardSound.casts
                            }
                            dragging = id
                            dragOffset = value.translation
                            client.aim(x: rowFraction(value.location.x), y: value.location.y / max(size.height, 1), card: id)
                        }
                        .onEnded { value in
                            // Today's rules (`FightDrop`), with the You card as one more hero: a support card dropped on a
                            // party card or the You card is played on them if it can be; otherwise dropped on a monster,
                            // dragged up past the line or flicked up releases it (a self card then goes on you).
                            let hero = card.isAttack ? nil : heroUnder(value.location, raid: raid)
                            switch FightDrop.outcome(isAttack: card.isAttack, overHero: hero != nil,
                                                     heroAccepts: hero.map { accepts(card, $0) } ?? false,
                                                     overLivingMonster: monsterUnder(value.location, raid: raid) != nil,
                                                     draggedUp: value.translation.height < -90 || value.predictedEndTranslation.height < -260) {
                            case .onHero:
                                if let hero { castCard(card, heroSlot: hero.slot == client.mySlot ? nil : hero.slot); selected = nil }
                            case .release:
                                // Let go over a monster, a support card goes on you when the rules allow it
                                // (`FightDrop.result`); an ally card keeps today's rule (`release`).
                                if !card.isAttack, monsterUnder(value.location, raid: raid) != nil,
                                   FightDrop.result(target: card.target.rawValue, selfLegal: FightDrop.selfLegal(target: card.target.rawValue),
                                                    zone: .monster) == .castOnYou {
                                    castCard(card)
                                    selected = nil
                                } else {
                                    release(card, at: value.location, raid: raid)
                                }
                            case .refuse, .nothing: break
                            }
                            client.endAim()
                            if cardSound.casts == cardSound.dragStart { SoundPlayer.shared.cue("ui.card.return") }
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

    /// Whether a support card can be played on `hero` (the same rule as picking them with a tap, `FightDrop.heroAccepts`):
    /// on you the cards that go on yourself; on a teammate Revive and Heal also go on a knocked-down one.
    private func accepts(_ card: RaidCard, _ hero: PlayerHero) -> Bool {
        FightDrop.heroAccepts(target: card.target.rawValue, isMe: hero.slot == client.mySlot, up: hero.life == .up,
                              unconscious: hero.life == .unconscious, revive: card.revive, healCatch: card.healCatch)
    }

    /// The living monster whose column of the monster panel is under `point` (global): its whole column, top to bottom,
    /// not just its art (`MonsterColumns`), so monsters are easy to hit.
    private func monsterUnder(_ point: CGPoint, raid: PlayerRaidView) -> Int? {
        let columns = raid.monsters.filter(\.alive).compactMap { m in
            monsterFrames[m.index].map { MonsterColumns.Column(index: m.index, minX: Double($0.minX), maxX: Double($0.maxX)) }
        }
        return MonsterColumns.hit(x: Double(point.x), y: Double(point.y), columns: columns,
                                  top: Double(monsterPanelFrame.minY), bottom: Double(monsterPanelFrame.maxY))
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
            castCard(card, monster: card.usesMonsterAim ? index : nil)
        } else if card.target == .ally {
            let mates = client.teammates.filter { card.name == "Revive" ? $0.down : !$0.down }
            if mates.count == 1 { castCard(card, heroSlot: mates[0].slot) }
            // Nobody to give it to (it can't go on you): say why instead of doing nothing.
            else if mates.isEmpty { dropReason = card.name == "Revive" ? "Revive: nobody is knocked down" : "\(card.name): no teammate to help" }
            else { selected = card.wireID }
        } else {
            castCard(card)
        }
    }

    private func hint(for card: RaidCard?) -> String {
        if reviveHint, card == nil { return "Revive: nobody is knocked down right now" }
        guard let card else { return FightHint.idle }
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
        // Tournament entries of the old id are withdrawn first (not orphaned), then the new id is used.
        tournament.clearPlayer(newPlayerID: client.playerIDData)
        chosen = .menu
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
        if arenaMode, let o = arena.opponent, let peer = arena.hub?.state.peers.first(where: { $0.peerKey == o.peerKey }) {
            return (peer, "Opponent")
        }
        return (hostPeer, "Host")
    }

    /// Where this player is, for presence metadata (`at`): the mesh graph shows heroes in a
    /// lobby or game, and device codes elsewhere.
    private var presencePlace: PresencePlace {
        // The Tournament lobby reports `lobby` (call: no new presence value, which older builds would not know).
        if tournamentMode { return .lobby }
        if arenaMode {
            if case .lobby = arena.phase { return .menu }
            return .arena
        }
        if inRoom { return .raid }
        if inLobby { return .lobby }
        return .menu
    }

    /// Joined a Raid table, waiting for the host to start.
    private var inLobby: Bool {
        guard !arenaMode, connected, !inRoom, case .connected = client.phase else { return false }
        return true
    }

    /// A tablet-sized window: its smallest side (safe area included, so it doesn't change with the orientation) is at
    /// least `ArenaDuelLayout.tabletSwDp`. The Arena's column then fills the width (Android: `smallestScreenWidthDp`).
    private static func isTablet(_ geo: GeometryProxy) -> Bool {
        let i = geo.safeAreaInsets
        let w = geo.size.width + i.leading + i.trailing, h = geo.size.height + i.top + i.bottom
        return min(w, h) >= CGFloat(ArenaDuelLayout.tabletSwDp)
    }

    /// At a Raid table, or on the way to one (looking it up, connecting).
    private var atTable: Bool { client.phase != .idle || connected }

    /// Seated at a Raid table (the lobby, a room, the results): LEAVE is the way out, not the back arrow.
    private var seated: Bool { if case .connected = client.phase { return true } else { return false } }

    /// An Arena match is waiting or on, or the `RR_ARENA_MOCK=2v2` look-only mock is up for this launch.
    private var inMatch: Bool { arena.phase != .lobby || arena.mock }

    /// Game sound: the music for what shows (the plan's Decisions table): the Raid fight its wing, the Arena, the
    /// Tournament page, my tournament match or one I watch.
    private var music: MusicChoice {
        MusicRule.player(screen: screen, raidFighting: inRoom && client.results == nil, wing: client.roomWing,
                         tourneyMatch: tournamentMode && (inTourneyDuel || tournament.watching))
    }

    /// A cast from this screen, with its card sound.
    private func castCard(_ card: RaidCard, monster: Int? = nil, heroSlot: Int? = nil) {
        SoundPlayer.shared.cue("ui.card.cast")
        cardSound.casts += 1
        client.cast(card, monster: monster, heroSlot: heroSlot)
    }

    /// The top screen on show (`MainMenu.screen`): the player's choice, unless play is in progress.
    private var screen: MainMenu.Screen { MainMenu.screen(chosen: chosen, atTable: atTable, inMatch: inMatch) }

    /// The Main screen is on screen.
    private var atMenu: Bool { screen == .menu }

    /// Where SETTINGS, MY CODES, the LEADERBOARD and the mesh graph go back to ("‹ MENU", "‹ LOBBY", "‹ GAME").
    /// A match under SETTINGS (an Arena match, my tournament duel or one I watch) is the game too, as a Raid room.
    private var back: BackPlace {
        .phone(menu: atMenu, inRoom: (connected && inRoom) || (arenaMode && inMatch) || (tournamentMode && (inTourneyDuel || tournament.watching)))
    }

    /// The Arena is on screen (its lobby, a match or the mock).
    private var arenaMode: Bool { screen == .arena }

    /// The PvP Tournament lobby is on screen.
    private var tournamentMode: Bool { screen == .tournament }

    /// The fight is on screen (not the Arena, the run's results or a room's results).
    private var fighting: Bool {
        !arenaMode && !(connected && client.results != nil) && inRoom && client.roomResults == nil
    }

    /// The join screen is on screen (code, heroes).
    private var joining: Bool {
        guard !atMenu, !arenaMode, !tournamentMode, !(connected && client.results != nil), !inRoom else { return false }
        if connected, case .connected = client.phase { return false }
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
        case .connected:
            guard connected, let peer = hostPeer else { return "Reconnecting…" }
            return "Connected · \(peer.rttMs.map { "\($0) ms" } ?? "—") · \(LinkNames.describe(peer.transports))"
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
    /// Standing in the room's background art (the phone's monster panel): no tile panels, the text on a dark strip.
    var onBackdrop = false
    var office = false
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
                                armed: armed && m.alive, large: raid.monsters.count == 1 || m.boss, onBackdrop: onBackdrop, office: office,
                                // Narrow tiles (two or three to a row on a phone): two status rows, so "FROZEN · SHATTER IT"
                                // and the like aren't cut. Set by the room's layout, never by what shows: one art size per room.
                                statusRows: raid.monsters.count > 1 && artMax != .infinity ? 2 : 1,
                                artMax: tileArtMax(m, bossRow: bossRow),
                                artWireID: catalog?.monsterArt[m.wireID] ?? m.wireID,
                                telegraph: telegraph(m),
                                animated: MonsterAnimations.loaded(wireID: catalog?.monsterArt[m.wireID] ?? m.wireID),
                                receivedAt: raid.receivedAt, catalog: catalog,
                                onArtHeight: bossRow && m.boss ? { bossArtHeight = $0 } : nil)
                        .overlay { PopLayer(pops: pops.filter { $0.target == .monster(index: m.index) }, soft: onBackdrop) }
                        .onTapGesture { if m.alive { onTap(m.index) } }
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onFrame(m.index, $0) }
                        .accessibilityAddTraits(.isButton)
                        .accessibilityHint(armed ? "Casts the selected card at it" : "Select a card first")
                }
            }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onRowFrame($0) }
            // ROOM CLEARED is in the Message card.
        }
    }

    /// A seat's hero name, else its class (`PlayerLabel`); never "P<n>".
    private func heroName(_ slot: Int) -> String {
        let hero = raid.heroes.first { $0.slot == slot }
        return PlayerLabel.name(name: hero?.name, classTitle: hero.map { RaidCatalog.className($0.classID, in: catalog) })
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
        let target = ability.kind == .heal ? "HEALS" : ability.kind == .slam || m.abilityTarget == nil ? "ALL"
            : (m.abilityTarget == mySlot ? "YOU" : heroName(m.abilityTarget ?? 0).uppercased())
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
    /// In the room's background art: no panel; the text block sits on a dark strip edged in the monster's colour.
    var onBackdrop = false
    var office = false
    /// Rows for the status tags (FROZEN, POISON, MARKED and their hints): 2 on narrow tiles. Fixed per room.
    var statusRows = 1
    var artMax: CGFloat? = nil
    /// The sprite to draw: the monster's own (`monster_<wireId>`, castle and jungle monsters, Count Vharos, Gorrax, the Iron Tyrant),
    /// or for a boss still borrowing art (balance `art`) that elite's.
    var artWireID: UInt32? = nil
    /// The ability it's winding up, if any: the tile's warn outline and its accessibility label (the warning's text is
    /// in the Message card).
    var telegraph: Telegraph? = nil
    /// An animated monster (Adam Fish), once its sheets are decoded: drawn frame by frame instead of the static sprite.
    var animated: MonsterAnimations.Loaded? = nil
    /// When the State with `monster` arrived (the clip's clock).
    var receivedAt = Date()
    var catalog: RaidCatalog? = nil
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
        /// "YOU", a teammate's name ("MIRA") or "ALL".
        let target: String
        let msLeft: (Date) -> Int
    }

    private var accent: Color { monster.glow?.color ?? Palette.muted }
    /// The fixed rows of the text block under the art (points).
    static let nameRow: CGFloat = 20
    static let textRow: CGFloat = 15

    var body: some View {
        VStack(spacing: onBackdrop ? 2 : 4) {
            // In the room (the phone's monster panel), as the host's RaidScene: the name, BOSS tag, HP bar and status
            // above the monster, its feet on the panel's bottom edge (the room's floor).
            if onBackdrop { backdropText }
            if office {
                GeometryReader { geo in
                    let scale = OfficeScene.scale(in: geo.size)
                    let units = MonsterAnimations.description(wireID: artWireID ?? monster.wireID)?.displayUnits ?? 220
                    let side = CGFloat(units) * scale
                    ZStack {
                        RoomBackdropView(wing: "office_cubes")
                            .frame(width: OfficeScene.size.width * scale, height: OfficeScene.size.height * scale)
                        figure.frame(width: side, height: side)
                            .opacity(monster.alive ? 1 : 0.3).grayscale(monster.alive ? 0 : 1)
                            .offset(y: (OfficeScene.size.height / 2 - OfficeScene.actorCenter.y) * scale)
                    }
                    .frame(width: geo.size.width, height: geo.size.height)
                    .clipped()
                }
            } else {
                figure
                // Full size when there's room; shrinks (to 44) before anything else when the screen is short.
                .frame(minHeight: 44, maxHeight: artMax ?? (large ? 170 : 104), alignment: onBackdrop ? .bottom : .center)
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { onArtHeight?($0) }
                // Unbounded (wide layout): no taller than wide, so several monsters stay short tiles.
                .modifier(SquareAtMost(on: artMax == .infinity))
                .opacity(monster.alive ? 1 : 0.3)
                .grayscale(monster.alive ? 0 : 1)
            }

            // The text under the art (a tile, not in the room): fixed rows, each always there (blank when empty), so the
            // art keeps one size whatever shows (the weakness glowing or fading, a status). The room's warning lives in the
            // Message card only, never on the tile.
            if !onBackdrop {
            VStack(spacing: 4) {
                // Beside the name, not on the art: the tag never covers the sprite or its damage numbers.
                HStack(spacing: 4) {
                    if monster.boss { BossTag() }
                    Text(name.uppercased()).font(.px(.caption2, .bold))
                        .foregroundStyle(monster.alive ? (monster.boss ? Palette.gold : Palette.text) : Palette.muted)
                        .lineLimit(1).minimumScaleFactor(0.6)
                }
                .frame(height: Self.nameRow)
                GeometryReader { geo in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.black.opacity(0.5))
                        Capsule().fill(Color(red: 0.85, green: 0.25, blue: 0.25))
                            .frame(width: geo.size.width * CGFloat(monster.hpPercent) / 100)
                    }
                }
                .frame(height: 6)
                .animation(.easeOut(duration: 0.2), value: monster.hpPercent)
                Group {
                    if !monster.alive {
                        Text("DEFEATED").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
                    } else if let glow = monster.glow {
                        Label("WEAK: \(glow.label.uppercased())", systemImage: glow.symbol)
                            .font(.px(.caption2, .bold)).foregroundStyle(glow.color).lineLimit(1).minimumScaleFactor(0.6)
                    } else if !monster.boss {
                        Text("no weakness showing").font(.px(.caption2)).foregroundStyle(Palette.muted).lineLimit(1).minimumScaleFactor(0.6)
                    } else {
                        Color.clear
                    }
                }
                .frame(height: Self.textRow)
                let tags = [monster.frozen ? (isWarrior ? "FROZEN · SHATTER IT" : "FROZEN") : nil,
                            monster.poisoned ? "POISON · FIRE = FLARE" : nil,
                            monster.marked ? "MARKED +50%" : nil, monster.setups.isEmpty ? nil : monster.setups].compactMap { $0 }
                Text(monster.alive && !tags.isEmpty ? tags.joined(separator: " · ") : " ").font(.px(.caption2, .bold))
                    .foregroundStyle(monster.frozen ? RaidElement.ice.color : (monster.marked ? RaidElement.holy.color : RaidElement.poison.color))
                    .multilineTextAlignment(.center)
                    .lineLimit(statusRows).minimumScaleFactor(0.7)
                    .frame(height: Self.textRow * CGFloat(statusRows))
            }
            }
        }
        .padding(.horizontal, onBackdrop ? 3 : 8).padding(.top, onBackdrop ? 3 : 8).padding(.bottom, onBackdrop ? 0 : 8)
        // In the room every monster stands on the same floor: the tile fills the row's height, its content at the bottom.
        .frame(maxWidth: .infinity, maxHeight: onBackdrop ? .infinity : nil, alignment: .bottom)
        .background { if !onBackdrop { RoundedRectangle(cornerRadius: 10).fill(Palette.panel) } }
        // Each monster's own color (by position), matching the damage numbers it deals. In the room: an outline only
        // while armed (a picked attack) or winding up.
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : (telegraph != nil && monster.alive ? Palette.warn : (onBackdrop ? .clear : Palette.monster(monster.index))),
                                                           lineWidth: armed || (telegraph != nil && monster.alive) ? 3 : 2))
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(monster.boss ? "Boss " : "")\(name), \(monster.hpPercent) percent\(monster.glow.map { ", weak to \($0.label)" } ?? "")\(telegraph.map { ", winding up \($0.name) on \($0.target)" } ?? "")")
        .accessibilityValue(monster.alive ? monster.setups : "")
    }

    private var figure: some View {
        ZStack(alignment: onBackdrop ? .bottom : .center) {
            if let glow = monster.glow, monster.alive {
                if onBackdrop {
                    // In the room: a soft halo behind the monster, not a tinted box over the room's art.
                    GeometryReader { geo in
                        RadialGradient(colors: [glow.color.opacity(0.45), glow.color.opacity(0)], center: .center,
                                       startRadius: 0, endRadius: min(geo.size.width, geo.size.height) * 0.5)
                    }
                } else {
                    Circle().fill(glow.color.opacity(0.35)).blur(radius: 18).padding(10)
                }
            }
            if let animated {
                AnimatedMonsterArt(monster: monster, receivedAt: receivedAt, loaded: animated, catalog: catalog)
                    .colorMultiply(monster.frozen ? Color(red: 0.65, green: 0.88, blue: 1) : .white)
                    .shadow(color: monster.glow?.color ?? .clear, radius: monster.alive ? 6 : 0)
            } else if let cg = MonsterArt.cgImage(wireID: artWireID ?? monster.wireID) {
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
    }

    /// In the room's art, above the monster (as the host draws it): a slim text block, so the monsters stand larger. The
    /// name (and BOSS tag), the HP bar (edged in the monster's own colour, as its damage numbers), then the weakness and
    /// status together on `statusRows` lines. Fixed rows, so the art keeps one size whatever shows. No wind-up line: the
    /// warning is a message, and every message is in the Message card (the tile keeps its warn outline).
    private var backdropText: some View {
        let row: CGFloat = 13
        let weak = monster.alive ? monster.glow.map { "WEAK: \($0.label.uppercased())" } : nil
        let tags = [weak,
                    monster.frozen ? (isWarrior ? "FROZEN · SHATTER IT" : "FROZEN") : nil,
                    monster.poisoned ? "POISON · FIRE = FLARE" : nil,
                    monster.marked ? "MARKED +50%" : nil, monster.setups.isEmpty ? nil : monster.setups].compactMap { $0 }
        let status = !monster.alive ? "DEFEATED" : (tags.isEmpty ? " " : tags.joined(separator: " · "))
        let statusColor = !monster.alive ? Palette.muted
            : (monster.frozen ? RaidElement.ice.color : (monster.marked ? RaidElement.holy.color
            : (monster.poisoned ? RaidElement.poison.color : (monster.glow?.color ?? Palette.muted))))
        return VStack(spacing: 2) {
            HStack(spacing: 4) {
                if monster.boss { BossTag() }
                Text(name.uppercased()).font(.px(.caption2, .bold))
                    .foregroundStyle(monster.alive ? (monster.boss ? Palette.gold : Palette.text) : Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.6)
            }
            .frame(height: 16)
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Rectangle().fill(Color.black.opacity(0.7))
                    Rectangle().fill(Color(red: 0.85, green: 0.25, blue: 0.25))
                        .frame(width: geo.size.width * CGFloat(monster.hpPercent) / 100)
                }
                .overlay(Rectangle().stroke(Palette.monster(monster.index), lineWidth: 1))
            }
            .frame(height: 6)
            .animation(.easeOut(duration: 0.2), value: monster.hpPercent)
            Text(status).font(.px(.caption2, .bold)).foregroundStyle(statusColor)
                .multilineTextAlignment(.center)
                .lineLimit(statusRows).minimumScaleFactor(0.6)
                .frame(height: row * CGFloat(statusRows))
        }
        .shadow(color: .black, radius: 0, x: 1, y: 1)
        .padding(.horizontal, 4).padding(.vertical, 2)
        .background(Color.black.opacity(0.4), in: RoundedRectangle(cornerRadius: 4))
    }
}

/// Teammates (and you) as small character sheets in the PixelLab frame: portrait, name, class, HP,
/// and status. Tap one to play the selected support card on them.
struct PartyStrip: View {
    let heroes: [PlayerHero]
    let mySlot: Int?
    /// Class names for the labels (`RaidCatalog.className`).
    var catalog: RaidCatalog? = nil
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
        HeroCard(hero: h, isMe: h.slot == mySlot, armed: armed, compact: compact, className: RaidCatalog.className(h.classID, in: catalog))
            .overlay(alignment: .top) { if h.slot == targetSlot && !h.down { TargetTag() } }
            .overlay { PopLayer(pops: pops.filter { $0.target == .hero(slot: h.slot) }) }
            .onTapGesture { onTap(h.slot) }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onFrame?(h.slot, $0) }
    }
}

extension PlayerHero {
    var protectionDescription: String {
        [regenTicks > 0 ? "\(regenTicks) healing ticks left" : nil,
         ward > 0 ? "Ward \(ward)" : nil].compactMap { $0 }.joined(separator: ", ")
    }
}

struct HeroCard: View {
    let hero: PlayerHero
    let isMe: Bool
    let armed: Bool
    var compact = false
    /// The class's name (`RaidCatalog.className`).
    var className: String = ""

    var body: some View {
        Group {
            if compact { compactBody } else { fullBody }
        }
        .modifier(HeroLifeLook(hero: hero, compact: compact))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(armed ? Palette.gold : .clear, lineWidth: 3).shadow(color: Palette.gold, radius: armed ? 6 : 0))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(isMe ? "You" : name), \(hero.classID), \(stateText)")
        .accessibilityValue(hero.protectionDescription)
        .accessibilityAddTraits(.isButton)
    }

    private var slotColor: Color { Palette.slots[hero.slot % Palette.slots.count] }
    /// The hero's name (else the class), in the slot's colour: no "P<n>" tag.
    private var name: String { isMe ? "YOU" : PlayerLabel.name(name: hero.name, classTitle: classTitle) }
    private var classTitle: String { className.isEmpty ? PlayerLabel.classTitle(classID: hero.classID, catalogName: nil) : className }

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
                        Text(name).font(.px(.caption2, .bold)).foregroundStyle(slotColor)
                        if hero.bot { BotTag() }
                        if hero.regenTicks > 0 { Text("+×\(hero.regenTicks)").foregroundStyle(.green) }
                        if hero.ward > 0 { Text("W\(hero.ward)").foregroundStyle(.cyan) }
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

    /// The larger frame (normal portrait phones, the wide side column): portrait over name, class, HP. Kept short so the
    /// monster panel above keeps its art: guard and taunt sit beside the name.
    private var fullBody: some View {
        VStack(spacing: 3) {
            ZStack(alignment: .bottomTrailing) {
                PortraitBadge(id: hero.portraitID, size: 42)
                    .grayscale(hero.down ? 1 : 0)
                if hero.shielded {
                    Image(systemName: "shield.fill").font(.px(.caption2)).foregroundStyle(RaidElement.holy.color)
                        .padding(3).background(Palette.background.opacity(0.85), in: Circle())
                }
            }
            HStack(spacing: 3) {
                Text(name).font(.px(.caption2, .bold)).foregroundStyle(slotColor)
                if hero.bot { BotTag() }
                if hero.regenTicks > 0 { Text("+×\(hero.regenTicks)").foregroundStyle(.green) }
                        if hero.ward > 0 { Text("W\(hero.ward)").foregroundStyle(.cyan) }
                        if hero.guarded { Image(systemName: "person.2.fill").font(.px(size: 9)).foregroundStyle(.orange) }
                if hero.taunting { Image(systemName: "exclamationmark.triangle.fill").font(.px(size: 9)).foregroundStyle(Palette.warn) }
            }
            .lineLimit(1).minimumScaleFactor(0.7)
            Text(classTitle).font(.px(size: 9, .semibold)).foregroundStyle(Palette.muted)
            hpBar
            hpText
        }
        // Clear of the frame's border (42 / 51 / 47 image px at 0.38 pt per pixel).
        .padding(.horizontal, 20)
        .padding(.top, 19)
        .padding(.bottom, 19)
        .frame(maxWidth: .infinity)
        .background(FramePanel("hero_card_frame", pixelScale: 0.38))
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

/// The heal catch's timing: the marker runs across the window; tapping (or swiping up) in the gold zone is best.
/// Accuracy `1 − |progress − 0.6| / 0.5`; a tap after the window (or none) is a miss (the host lands the 30 % heal).
enum HealCatch {
    /// Where the marker is perfect, as a share of the window (`HealCatchGrade.sweet`).
    static let sweet = HealCatchGrade.sweet

    /// How far the marker has run at `date`: 0 at the prompt, 1 when the window closes.
    static func progress(_ pending: PendingCatch, at date: Date) -> Double {
        date.timeIntervalSince(pending.receivedAt) * 1000 / Double(max(1, pending.windowMs))
    }

    /// A tap at `progress`: caught with its accuracy, or a miss once the window has closed (`HealCatchGrade`, tested).
    static func resolve(_ progress: Double, answer: (Bool, Double) -> Void) {
        let grade = HealCatchGrade.answer(progress: progress)
        answer(grade.success, grade.accuracy)
    }
}

/// The catch's timing bar: the gold sweet spot and the running marker.
struct HealCatchBar: View {
    let progress: Double
    var height: CGFloat = 14

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(Color.black.opacity(0.6))
                Capsule().fill(Palette.gold.opacity(0.7))
                    .frame(width: geo.size.width * 0.2).offset(x: geo.size.width * (HealCatch.sweet - 0.1))
                Rectangle().fill(.white).frame(width: 4).offset(x: geo.size.width * min(1, progress))
            }
        }
        .frame(height: height)
    }
}

/// The heal catch in the Message card: "HEAL FROM MIRA" and the timing bar on one line (the timing hint is VoiceOver's
/// hint only). The card itself takes the tap or swipe up (`HealCatch`); a window that runs out
/// answers a miss.
struct HealCatchRow: View {
    let pending: PendingCatch
    /// The healer's name (`TableClient.playerName`).
    let from: String
    /// "TAP OR SWIPE UP · MISS …% · CATCH …% · PERFECT …%" (RaidCatalog.healCatchText).
    let hint: String
    let answer: (Bool, Double) -> Void

    var body: some View {
        TimelineView(.animation) { context in
            let progress = HealCatch.progress(pending, at: context.date)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 8) {
                    Image(systemName: "sparkles").font(.px(size: 13, .bold)).foregroundStyle(RaidElement.holy.color)
                    Text("HEAL FROM \(from.uppercased())").font(.px(.callout, .bold)).foregroundStyle(Palette.ok)
                        .lineLimit(1).minimumScaleFactor(0.6)
                    HealCatchBar(progress: progress, height: 10).frame(minWidth: 70)
                }
            }
            .frame(maxHeight: .infinity)
            .onChange(of: progress >= 1) { _, done in if done { answer(false, 0) } }
        }
        // VoiceOver: the row is the button (it exists only while a catch is pending); a double-tap catches at the sweet spot.
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Heal incoming from \(from)")
        // The timing hint left the card (two lines, 2026-11-22); VoiceOver still reads it.
        .accessibilityHint("Double-tap to catch it. \(hint)")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { HealCatch.resolve(HealCatch.sweet, answer: answer) }
    }
}

/// "Heal incoming" on the results screen (no Message card there): a strip at the bottom with the timing bar. Tap
/// (or swipe up) while the marker is in the gold zone (`HealCatch`).
struct CatchOverlay: View {
    let pending: PendingCatch
    let from: String
    /// "TAP OR SWIPE UP · MISS …% · CATCH …% · PERFECT …%" (RaidCatalog.healCatchText, from balance `heal`).
    let hint: String
    /// A short screen: no sparkles, less padding.
    var compact = false
    let answer: (Bool, Double) -> Void

    var body: some View {
        TimelineView(.animation) { context in
            let progress = HealCatch.progress(pending, at: context.date)
            VStack(spacing: compact ? 6 : 10) {
                Text("HEAL INCOMING FROM \(from)").font(.px(.headline)).foregroundStyle(Palette.ok)
                if !compact {
                    Image(systemName: "sparkles").font(.px(size: 44)).foregroundStyle(RaidElement.holy.color)
                        .scaleEffect(1 + 0.15 * sin(progress * 12))
                }
                HealCatchBar(progress: progress)
                Text(hint).font(.px(.caption2, .bold)).foregroundStyle(Palette.muted)
            }
            .padding(compact ? 10 : 16)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Palette.background.opacity(0.94), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
            .onTapGesture { HealCatch.resolve(progress, answer: answer) }
            .gesture(DragGesture(minimumDistance: 20).onEnded { v in if v.translation.height < -30 { HealCatch.resolve(progress, answer: answer) } })
            .onChange(of: progress >= 1) { _, done in if done { answer(false, 0) } }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { HealCatch.resolve(HealCatch.sweet, answer: answer) }
        }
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
    /// The pips' height: 12 in a fight; the Arena's party card uses `ArenaLayout.gaugeDp` (large: `gaugeLargeDp`).
    var pipHeight: CGFloat = 12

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
                .frame(height: pipHeight)
            }
        }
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
struct HeroLifeLook: ViewModifier {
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

    /// One belt slot (the empty ones too).
    static let size = CGSize(width: 40, height: 36)
    static let compactSize = CGSize(width: 32, height: 32)
    var size = BeltPotion.size

    var body: some View {
        Image(systemName: "flask.fill")
            .font(.px(size: 16, .bold))
            .foregroundStyle(color)
            .shadow(color: .black, radius: 0, x: 1, y: 1)
            .frame(width: size.width, height: size.height)
            .background(FramePanel("button_frame", pixelScale: 0.3))
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(selected ? Palette.gold : .clear, lineWidth: 3).shadow(color: Palette.gold, radius: selected ? 5 : 0))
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
                // Its full height: the monster panel gives up height first.
                .fixedSize(horizontal: false, vertical: true)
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
    /// A phone on its side: the outcome on the left, the prize code on the right, each scrolling (smaller text, so
    /// LEAVE fits without scrolling). The caller doesn't wrap it in a scroll view.
    var twoColumns = false
    let onLeave: () -> Void

    var body: some View {
        if twoColumns {
            HStack(alignment: .top, spacing: 16) {
                ScrollView {
                    VStack(spacing: 8) {
                        outcome(small: true)
                        waiting
                        PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true, action: onLeave)
                    }
                    .frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize)
                ScrollView {
                    if let claim, let status { ClaimCodeCard(claim: claim, status: status, compact: true) }
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(maxWidth: .infinity)
            }
        } else {
            VStack(spacing: compact ? 8 : 14) {
                outcome(small: false)
                if let claim, let status { ClaimCodeCard(claim: claim, status: status, compact: compact) }
                waiting
                PixelButton("LEAVE", icon: "rectangle.portrait.and.arrow.right", compact: true, action: onLeave)
            }
            .padding(20)
            .frame(maxWidth: .infinity)
        }
    }

    private var waiting: some View {
        Text("Waiting for the host to start the next raid…").font(.px(.callout)).foregroundStyle(Palette.muted)
            .multilineTextAlignment(.center)
    }

    /// Crown or skull, the title, rooms cleared and the score.
    @ViewBuilder
    private func outcome(small: Bool) -> some View {
        let icon: CGFloat = small ? 36 : (compact ? 48 : 72)
        let line: Font = small ? .px(size: 16, .bold) : .px(.title3, .bold)
        if results.victory { PixelCrown().frame(width: icon, height: icon) }
        else if results.defeat { PixelSkull().frame(width: icon, height: icon) }
        Text(results.title).font(.px(size: small ? 26 : (compact ? 30 : 40), .heavy))
            .foregroundStyle(results.defeat ? Palette.blood : Palette.gold)
        if results.victory {
            Text("The boss is defeated!").font(line).foregroundStyle(Palette.gold)
        }
        Text("Rooms cleared: \(results.roomsCleared)\(results.roomCount > 0 ? "/\(results.roomCount)" : "")").font(line).foregroundStyle(Palette.text)
        Text("Score: \(NumberText.grouped(results.score))").font(line).foregroundStyle(Palette.gold)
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
    /// The Message card's warning (2026-11-22): one line — ⚠ title, the counters and hit if they fit, countdown and a
    /// compact INTERRUPT (32 pt tall) — with the sweep as a thin underline.
    var oneLine = false
    /// Inside the Message card: no panel or outline of its own (the card's frame is the chrome); the last second still flashes.
    var bare = false
    /// The bot's finger is tapping the button (read every frame).
    var pressed: (Date) -> Bool = { _ in false }
    let onInterrupt: () -> Void
    /// The button's frame (global), nil once it's gone (the bot finger's source).
    var onButtonFrame: (CGRect?) -> Void = { _ in }

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.1)) { context in
            let ms = raid.abilityMsLeft(monster, at: context.date)
            let color = monster.frozen ? RaidElement.ice.color : (ability.kind == .heal ? Palette.ok : (ability.signature ? Palette.gold : Palette.warn))
            // The last second flashes.
            let flash = ms < 1000 && Int(context.date.timeIntervalSinceReferenceDate * 6) % 2 == 0
            let pressing = pressed(context.date)
            if oneLine {
                oneLineBody(ms: ms, color: color, flash: flash, pressing: pressing)
            } else if onMe {
                if compact { compactFull(ms: ms, color: color, flash: flash, pressing: pressing) }
                else { full(ms: ms, color: color, flash: flash, pressing: pressing) }
            } else { line(ms: ms, color: color, pressing: pressing) }
        }
    }

    private var title: String {
        switch ability.kind {
        case .slam: "\(ability.name.uppercased()) · EVERYONE"
        // The monster heals itself: no one is hit, but everyone can stop it.
        case .heal: "\(ability.name.uppercased()) · IT HEALS"
        case .charge: "\(ability.name.uppercased()) ON YOU"
        }
    }

    /// The compact warning's one-line title: a heal names only the move ("EXECUTIVE RECOVERY"), so a narrow phone
    /// doesn't cut it to "… IT HEA…"; "IT HEALS" moves to the counters row (`compactCounters`).
    private var compactTitle: String { ability.kind == .heal ? ability.name.uppercased() : title }
    private var compactCounters: String { ability.kind == .heal ? "IT HEALS · \(ability.counters)" : ability.counters }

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
        .modifier(BannerChrome(bare: bare, fill: flash ? color.opacity(0.28) : Palette.panel, stroke: color, lineWidth: 3, radius: 12))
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
                    // Shrinks to fit rather than lose its end ("ALWAYS ROCK ON YOU" on a narrow phone at a large size).
                    Text(compactTitle).font(.px(size: 15, .heavy)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.4)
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
                    Text(compactCounters).font(.px(.caption2, .bold)).foregroundStyle(Palette.gold).lineLimit(2).minimumScaleFactor(0.7)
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
        .modifier(BannerChrome(bare: bare, fill: flash ? color.opacity(0.28) : Palette.panel, stroke: color, lineWidth: 2.5, radius: 10))
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Warning: \(title), \(ms / 1000) seconds. Counters: \(ability.counters)")
    }

    /// One line: "⚠ ALWAYS ROCK ON YOU  SHIELD · DODGE · … -96 HP  1.8s [INTERRUPT]". The title shrinks to fit; the
    /// counters and the hit show only when they fit at their size (else they're dropped); the sweep is an underline.
    private func oneLineBody(ms: Int, color: Color, flash: Bool, pressing: Bool) -> some View {
        let fraction = monster.abilityWindupMs > 0 ? min(1, Double(ms) / Double(monster.abilityWindupMs)) : 0
        let text = onMe ? title : "\(ability.name.uppercased()) ON \(targetLabel)"
        let details = onMe ? ability.counters + (damage.map { $0 > 0 ? " · -\(NumberText.grouped($0)) HP" : "" } ?? "") : ""
        return HStack(spacing: 6) {
            Image(systemName: "exclamationmark.triangle.fill").font(.px(size: 12, .bold)).foregroundStyle(color)
            Text(text).font(.px(.callout, .heavy)).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.4)
                .layoutPriority(1)
            if !details.isEmpty {
                ViewThatFits(in: .horizontal) {
                    Text(details).font(.px(.caption2, .bold)).foregroundStyle(Palette.gold).lineLimit(1).fixedSize()
                    Color.clear.frame(width: 0, height: 0)
                }
            }
            Spacer(minLength: 2)
            Text(monster.frozen ? "FROZEN" : TelegraphText.seconds(ms)).font(.px(.callout, .heavy)).foregroundStyle(Palette.text)
                .monospacedDigit().lineLimit(1).fixedSize()
            compactInterrupt(pressing)
        }
        .frame(maxHeight: .infinity)
        .overlay(alignment: .bottom) {
            GeometryReader { geo in
                Capsule().fill(color).frame(width: geo.size.width * fraction, height: 2)
            }
            .frame(height: 2)
            .offset(y: 1)
        }
        .background(flash ? color.opacity(0.28) : Color.clear)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Warning: \(text), \(ms / 1000) seconds. Counters: \(ability.counters)")
    }

    /// The one-line warning's INTERRUPT: compact but a comfortable tap (32 pt tall, reaching into the row's margins).
    @ViewBuilder
    private func compactInterrupt(_ pressing: Bool) -> some View {
        if !interruptReady {
            Text("USED").font(.px(.caption2, .bold)).foregroundStyle(Palette.muted).lineLimit(1).fixedSize()
                .accessibilityLabel("Interrupt used")
        } else if canAct {
            Button(action: onInterrupt) {
                Text("INTERRUPT").font(.px(size: 12, .bold)).foregroundStyle(Palette.warn).lineLimit(1).fixedSize()
                    .padding(.horizontal, 10)
                    .frame(minHeight: CGFloat(FightMessage.Layout.interruptHeight))
                    .background { FramePanel("button_frame", pixelScale: 0.25) }
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.vertical, -CGFloat(FightMessage.Layout.interruptHeight - FightMessage.Layout.firstLine) / 2)
            .scaleEffect(pressing ? 0.92 : 1)
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onButtonFrame($0) }
            .onDisappear { onButtonFrame(nil) }
            .accessibilityHint("Cancels \(ability.name). Once per run.")
        }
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
        .modifier(BannerChrome(bare: bare, fill: Palette.panel, stroke: color.opacity(0.6), lineWidth: 1.5, radius: 10))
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

/// A warning's own panel and outline, or none inside the Message card (`bare`), where only a flash fill stays.
private struct BannerChrome: ViewModifier {
    let bare: Bool
    let fill: Color
    let stroke: Color
    let lineWidth: CGFloat
    let radius: CGFloat

    func body(content: Content) -> some View {
        if bare {
            content.background(fill == Palette.panel ? Color.clear : fill)
        } else {
            content
                .background(fill, in: RoundedRectangle(cornerRadius: radius))
                .overlay(RoundedRectangle(cornerRadius: radius).stroke(stroke, lineWidth: lineWidth))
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

/// Game sound: how many casts this screen made, and the count when the current drag began (a reference, so a drag's
/// end sees the casts its own handler just made).
final class CardSoundCount {
    var casts = 0
    var dragStart = 0
}
