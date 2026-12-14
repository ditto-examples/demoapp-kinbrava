import SpriteKit
import SwiftUI

/// The host screen, a NavigationSplitView (docs/guide/06-game-flow-and-screens.md, "Host"):
/// - **main view** (left column): join code, Start room, network summary + the cog (System Configuration),
///   players, and the mesh graph icon (top right of the main view). It can be hidden and
///   shown with the sidebar button. On the Mac it starts open; on the iPad it starts hidden, so an
///   untouched booth iPad shows the raid scene (with its JOIN WITH CODE line) or the booth display
///   uncovered (UIKit sometimes put the open sidebar over the dimmed detail, even in landscape).
/// - **detail view** (right): the raid scene, filling 98% of the space it has.
/// - **inspector** (drawer on the right, off by default): Application Information,
///   Ditto Logs and Application Logs, plus the Ditto log level and the support bundle.
public struct HostLobbyView: View {
    private let table: TableHost
    private let bootstrap: DittoBootstrap
    /// The host app's "remove bot-only records" (System Configuration → PRIZES); nil hides the row.
    private let botRecords: BotRecordsRemoval?
    /// The PvP Tournament registration (RAID | PVP TOURNAMENT); nil: no tournament controls.
    private let tournament: TournamentHost?
    #if os(iOS)
    /// iPad: the detail only at launch, never the sidebar over it; the sidebar button opens the main view.
    @State private var columns: NavigationSplitViewVisibility = .detailOnly
    #else
    @State private var columns: NavigationSplitViewVisibility = .all
    #endif
    @State private var showInspector = false
    @State private var showMesh = ProcessInfo.processInfo.environment["RR_MESH"] == "1" // test runs: open the mesh graph at launch
    /// System Configuration (the cog). `RR_CONFIG=1` (test runs) opens it at launch.
    /// The window's size, for System Configuration's sheet on a Mac (`ConfigLayout.sheetSize`).
    @State private var windowSize = CGSize(width: 1280, height: 800)
    @State private var showNetwork = ProcessInfo.processInfo.environment["RR_CONFIG"] == "1"
    @State private var scene = RaidScene()
    /// Event stats: the LEADERBOARD and CLAIM screens. `RR_STATS=leaderboard|claim` opens one at launch (test runs).
    @State private var showBoard = ProcessInfo.processInfo.environment["RR_STATS"] == "leaderboard"
    @State private var showClaim = ProcessInfo.processInfo.environment["RR_STATS"] == "claim"

    public init(table: TableHost, bootstrap: DittoBootstrap, tournament: TournamentHost? = nil, botRecords: BotRecordsRemoval? = nil) {
        self.table = table
        self.bootstrap = bootstrap
        self.tournament = tournament
        self.botRecords = botRecords
    }

    public var body: some View {
        NavigationSplitView(columnVisibility: $columns) {
            HostMainView(table: table, bootstrap: bootstrap, tournament: tournament, showMesh: $showMesh, showNetwork: $showNetwork, showBoard: $showBoard, showClaim: $showClaim)
                .navigationSplitViewColumnWidth(min: 300, ideal: 360, max: 480)
        } detail: {
            Group {
                // PVP TOURNAMENT: the booth display; the raid scene (kept in `scene`) comes back with RAID.
                if let tournament, tournament.mode == .tournament {
                    HostTournamentBoardView(tournament: tournament)
                } else {
                    HostDetailView(scene: scene, table: table)
                }
            }
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Button { showInspector.toggle() } label: {
                            Label("Inspector", systemImage: "sidebar.right")
                        }
                        .help("Application information and logs")
                        .accessibilityLabel(showInspector ? "Hide the inspector" : "Show the inspector")
                    }
                }
                #if os(iOS)
                .toolbarBackground(.hidden, for: .navigationBar)
                #endif
        }
        .navigationSplitViewStyle(.balanced)
        .inspector(isPresented: $showInspector) {
            HostInspectorView(table: table, bootstrap: bootstrap)
                .inspectorColumnWidth(min: 320, ideal: 420, max: 640)
        }
        .tint(Palette.gold)
        .preferredColorScheme(.dark)
        .font(.px(.body)) // default for text without its own font
        .onGeometryChange(for: CGSize.self) { $0.size } action: { windowSize = $0 }
        .sheet(isPresented: $showNetwork) {
            HostConfigSheet(table: table, bootstrap: bootstrap,
                            raidPaused: table.pauseLine,
                            onOpenMesh: { showNetwork = false; later { showMesh = true } },
                            onOpenInspector: { showNetwork = false; later { showInspector = true } },
                            onOpenLeaderboard: { showNetwork = false; later { showBoard = true } },
                            onOpenClaim: { showNetwork = false; later { showClaim = true } },
                            botRecords: botRecords,
                            onClose: { showNetwork = false })
                #if os(macOS)
                .frame(width: ConfigLayout.sheetSize(window: windowSize).width, height: ConfigLayout.sheetSize(window: windowSize).height)
                #endif
        }
        // The secret entry: `adam_fish` + the search icon makes the next run Ditto Office (lobby only).
        .meshGraphCover(isPresented: $showMesh, ditto: bootstrap.ditto) { [table] in table.secretSearch($0) }
        .statsCover(isPresented: $showBoard) {
            LeaderboardView(status: bootstrap.status, event: TableEvent(table.settings.effective.event).eventName, host: true) { showBoard = false }
        }
        .statsCover(isPresented: $showClaim) { ClaimView(status: bootstrap.status, ditto: { [bootstrap] in bootstrap.ditto }) { showClaim = false } }
        // Game sound: the music for what the booth shows (`MusicRule.host`).
        .onChange(of: music, initial: true) { _, m in SoundPlayer.shared.music(m) }
    }

    /// The host's music: in PVP TOURNAMENT mode the booth's screen (the champion's done view, a match, or registration and
    /// the bracket); otherwise a running Raid room's wing, or the menu track (lobby, results).
    private var music: MusicChoice {
        let tourney = tournament?.mode == .tournament
        var booth = BoothMusic.lobby
        if let t = tournament {
            if t.tournamentID != nil, t.stage == .done, t.ladder?.championName != nil { booth = .champion }
            else if t.booth != nil { booth = .match }
        }
        return MusicRule.host(tournamentMode: tourney, booth: booth, raidRunning: table.rules.started && table.results == nil,
                              wing: table.snapshot?.wing)
    }
}

/// After a sheet has gone (one presentation at a time).
@MainActor
private func later(_ action: @escaping @MainActor () -> Void) {
    Task { @MainActor in
        try? await Task.sleep(nanoseconds: 400_000_000)
        action()
    }
}

/// The detail view: the raid scene (480×360, aspect-fit) in a box 98% of the column's width and
/// height. The space around it is the scene's own background color, so no bars show.
struct HostDetailView: View {
    let scene: RaidScene
    let table: TableHost

    var body: some View {
        GeometryReader { geo in
            SpriteView(scene: scene, preferredFramesPerSecond: 60)
                .aspectRatio(4 / 3, contentMode: .fit)
                // The room results over the room (after every clear; after the boss, the run's totals into VICTORY).
                .overlay { HostResultsOverlay(table: table) }
                .frame(width: geo.size.width * 0.98, height: geo.size.height * 0.98)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .onAppear { scene.table = table }
        }
        .background(Palette.scene.ignoresSafeArea())
    }
}

/// The room results on the host, over the room: the table, "n/4 ready", the seconds left and the big CONTINUE
/// that moves everyone on. After the boss: the whole run's totals, VICTORY, and BACK TO LOBBY.
struct HostResultsOverlay: View {
    let table: TableHost

    var body: some View {
        if let board = table.roomResults {
            GeometryReader { geo in
                // Designed for a 640-point-wide room; bigger on a big iPad, never smaller than a phone's.
                let scale = min(1.8, max(1, geo.size.width / 640))
                ScrollView {
                    RoomResultsPanel(board: board, scale: scale, host: true, treasure: treasure(board), offer: board.lastRoom ? .none : .host,
                                     onContinue: { table.hostContinue() }) {
                        if board.lastRoom, table.results != nil {
                            PixelButton("BACK TO LOBBY", icon: "arrow.uturn.backward", compact: true) { table.backToLobby() }
                        }
                    }
                    .frame(maxWidth: min(geo.size.width * 0.92, 980 * scale / 1.8))
                    .padding(.vertical, 12)
                    .frame(maxWidth: .infinity, minHeight: geo.size.height)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
            .background(Color.black.opacity(0.35))
            .transition(.opacity)
        }
    }

    /// After a Treasure room: every potion its clear dropped and who took each (live: the snapshot follows the claims).
    private func treasure(_ board: RoomResultsBoard) -> TreasureShelf? {
        guard board.kind == .treasure, !board.lastRoom, let loot = table.snapshot?.loot else { return nil }
        return TreasureShelf(potions: loot.map { l in
            // A taker who has left keeps their name (`TableHost.nameBook`), not "HERO".
            let taker = l.claimedBy.map { id in table.nameBook.label(id: id, live: table.players.values.first { $0.playerID == id }.map(table.label)) }
            return TreasureShelf.Potion(id: l.lootID, itemWireID: l.itemWireID, name: l.name, takenBy: taker)
        })
    }
}

/// The main view (left column). In PVP TOURNAMENT mode the Raid's START ROOM / NEW CODE row, its difficulty and
/// results, and the host bots give way to `HostTournamentControls`, and the JOIN CODE gives way to the shared
/// `raidPaused` line (the Raid table takes no new seats then, `TableHost.seatsPaused`); LEADERBOARD / CLAIM, NETWORK
/// and the event log stay.
struct HostMainView: View {
    let table: TableHost
    let bootstrap: DittoBootstrap
    let tournament: TournamentHost?
    @Binding var showMesh: Bool
    @Binding var showNetwork: Bool
    @Binding var showBoard: Bool
    @Binding var showClaim: Bool
    @State private var confirmNewCode = false
    @State var confirmEnd = false
    private var status: DittoStatus { bootstrap.status }
    private var inTournament: Bool { tournament?.mode == .tournament }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                HStack {
                    GameBrand()
                    Spacer()
                    MeshGraphButton { showMesh = true }
                    CogButton { showNetwork = true }
                }
                if let tournament { HostModeSwitch(tournament: tournament) }
                VStack(alignment: .leading, spacing: 2) {
                    if let tournament, let line = inTournament ? tournament.text.raidPaused : table.pauseLine {
                        // No joinable code on show: a phone that typed it would wait for a room nobody can start. Also
                        // while a saved registration is resolved at launch (seats paused, fix5 N6), with the launch's
                        // line, the one the phone's refusal agrees with (fix6).
                        Text(line).font(.px(.callout, .bold)).foregroundStyle(Palette.muted)
                            .fixedSize(horizontal: false, vertical: true)
                    } else {
                        Text("JOIN CODE").font(.px(.caption)).foregroundStyle(Palette.muted)
                        Text(table.joinCode)
                            .font(.px(size: 56, .heavy))
                            .foregroundStyle(Palette.gold)
                            .tracking(8) // tracking, not kerning: the root `pixelText()` tracking would win over a kerning
                            .textSelection(.enabled)
                    }
                    Text("table \(TableHost.eventID):\(table.tableNo) · \(table.tablePublished ? "published" : "not published yet")")
                        .font(.px(.caption)).foregroundStyle(Palette.muted)
                    if let label = TableEventLabel.text(table: table.sharedEvent.tableLabel, event: table.sharedEvent.eventName) {
                        Text(label).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                            .accessibilityLabel("Event: \(label)")
                    }
                }
                // Start room and New code: pixel-art buttons on one row (Raid only).
                if !inTournament { HStack(spacing: 12) {
                    if table.hub != nil {
                        // On the results screen (VICTORY, DEFEAT, RAID OVER) the button names the result until Back to lobby.
                        PixelButton(table.results.map { $0.title } ?? (table.roomStarted ? "\(table.snapshot?.kind == .boss ? "BOSS" : "ROOM \((table.snapshot?.roomIndex ?? 0) + 1)") IN PROGRESS" : "START ROOM"),
                                    icon: table.results != nil ? "flag.checkered" : (table.roomStarted ? "hourglass" : "play.fill"), compact: true) { table.startRoom() }
                            .disabled(!table.canStart)
                    }
                    PixelButton("NEW CODE", icon: "arrow.triangle.2.circlepath", compact: true) { confirmNewCode = true }
                        .disabled(table.hub == nil)
                        .accessibilityLabel("Generate a new join code")
                        .confirmationDialog("Generate a new join code?", isPresented: $confirmNewCode, titleVisibility: .visible) {
                            Button("New join code") { Task { await table.newJoinCode(bootstrap: bootstrap) } }
                            Button("Cancel", role: .cancel) {}
                        } message: {
                            Text("Players already at the table stay connected. Anyone joining from now on needs the new code; the old one stops working.")
                        }
                } }
                DittoCredit()
                if let tournament, inTournament {
                    HostTournamentControls(tournament: tournament)
                } else {
                    raidControls
                }
                HStack(spacing: 12) {
                    PixelButton("LEADERBOARD", icon: "trophy", compact: true) { showBoard = true }
                    PixelButton("CLAIM", icon: "qrcode.viewfinder", compact: true) { showClaim = true }
                        .accessibilityLabel("Claim a prize: scan or type a player's code")
                }
                if let error = table.error ?? status.error {
                    Text(error).foregroundStyle(Palette.warn).font(.px(.callout))
                }
                NetworkSummary(table: table, status: status) { showNetwork = true }
                Text("PLAYERS").font(.px(.caption)).foregroundStyle(Palette.muted)
                if table.hub != nil, table.botFactory != nil, !inTournament { HostBotsSection(table: table) }
                if let hub = table.hub {
                    if hub.state.peers.isEmpty {
                        Text("no streams yet").foregroundStyle(Palette.muted).font(.px(.caption))
                    }
                    ForEach(hub.state.peers) { peer in
                        // Players by hero name only (presence metadata); the slot color tells them apart in the scene.
                        let slot = table.players.values.first { $0.peerKey == peer.peerKey }?.slot
                        PeerCard(peer: peer, color: slot.map { Palette.slots[$0 % Palette.slots.count] } ?? Palette.gold)
                    }
                    EventLog(events: hub.state.events)
                } else {
                    Text(status.started ? "starting streams…" : "starting Ditto…").foregroundStyle(Palette.muted)
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Palette.background.ignoresSafeArea())
    }
}

extension HostMainView {
    /// Difficulty before the start; End raid during it; the results and Back to lobby after it.
    @ViewBuilder
    var raidControls: some View {
        if let results = table.results {
            VStack(alignment: .leading, spacing: 8) {
                Text(results.title).font(.px(size: 28, .heavy))
                    .foregroundStyle(results.defeat ? Palette.warn : Palette.gold)
                if results.victory { Text("The boss is defeated!").font(.px(.callout, .bold)).foregroundStyle(Palette.gold) }
                Text("Rooms cleared: \(results.roomsCleared)\(results.roomCount > 0 ? "/\(results.roomCount)" : "") · Score: \(NumberText.grouped(results.score))")
                    .font(.px(.callout)).foregroundStyle(Palette.text)
                PixelButton("BACK TO LOBBY", icon: "arrow.uturn.backward", compact: true) { table.backToLobby() }
            }
            .padding(12)
            .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        } else if table.roomStarted {
            PixelButton("END RAID", icon: "flag.checkered", compact: true) { confirmEnd = true }
                .confirmationDialog("End this raid?", isPresented: $confirmEnd, titleVisibility: .visible) {
                    Button("End raid", role: .destructive) { table.endRaid() }
                    Button("Cancel", role: .cancel) {}
                } message: {
                    Text("Everyone sees the results, then you can take the table back to the lobby.")
                }
        } else {
            if table.dittoOfficeNext { HostDittoOfficeBanner(table: table) }
            // The players vote on their phones; the majority wins (a tie goes to the easier).
            let votes = table.snapshot?.players.compactMap(\.vote) ?? []
            let fixed = table.lockedDifficulty != nil
            VStack(alignment: .leading, spacing: 4) {
                Text(fixed ? "DIFFICULTY · SET BY HOST" : "DIFFICULTY · PLAYERS' VOTE").font(.px(.caption)).foregroundStyle(Palette.muted)
                Text(table.difficulty.title).font(.px(size: 24, .heavy)).foregroundStyle(Palette.gold)
                Text(RaidDifficulty.allCases.map { d in "\(d.title.capitalized) \(votes.filter { $0 == d }.count)" }.joined(separator: " · "))
                    .font(.px(.caption)).foregroundStyle(Palette.text)
                Text((fixed ? "Fixed in System Configuration (the cog); the phones' votes don't count. " : "Players pick on their phones; the majority wins, a tie goes to the easier. ") + "It sets how long the party has to revive a fallen hero: " + RaidDifficulty.allCases.map { "\($0.title.capitalized) \(table.catalog.reviveText($0).replacingOccurrences(of: " to revive", with: ""))" }.joined(separator: ", ") + ".")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
        }
    }
}

/// The host lobby's DITTO OFFICE banner (the secret entry, or `RR_DITTO_OFFICE`): the next run is the hidden level,
/// with the lobby line and a small BACK TO NORMAL. The mode clears by itself when that run ends.
struct HostDittoOfficeBanner: View {
    let table: TableHost

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text(DittoOfficeText.title).font(.px(size: 26, .heavy)).foregroundStyle(Palette.gold)
                Spacer(minLength: 8)
                Text("NEXT RUN").font(.px(.caption2, .bold)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 6).padding(.vertical, 2).background(Palette.gold, in: Capsule())
            }
            Text(DittoOfficeText.lobbyLine).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
            Text(table.dittoOfficeSwitch ? "Adam Fish, one room, his own numbers. Every run from this launch (RR_DITTO_OFFICE)."
                                         : "Adam Fish, one room, his own numbers. The next run only; then the difficulty below again.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted)
            Button { table.backToNormal() } label: {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.uturn.backward").font(.px(.caption2, .bold))
                    Text("BACK TO NORMAL").font(.px(.caption, .bold))
                }
                .foregroundStyle(Palette.muted)
                .padding(.horizontal, 8).padding(.vertical, 5)
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(Palette.muted.opacity(0.5)))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Back to normal: the next run is a normal run")
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.gold, lineWidth: 2))
        .accessibilityElement(children: .contain)
    }
}

/// The main view's NETWORK card: which radios are on, and the cog that opens the sheet.
struct NetworkSummary: View {
    let table: TableHost
    let status: DittoStatus
    let open: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("NETWORK").font(.px(.caption)).foregroundStyle(Palette.muted)
                Spacer()
                CogButton(action: open)
            }
            HStack(spacing: 6) {
                chip("Wi-Fi", icon: "net_wifi", on: status.transportSet.wifi)
                chip("P2P Wi-Fi", icon: "net_p2p", on: status.transportSet.p2pWifi)
                chip("Bluetooth", icon: "net_bluetooth", on: status.transportSet.bluetooth)
            }
            if table.touring {
                Text("Tour running: the whole table changes every \(TableHost.secondsPerMode) s")
                    .font(.px(.caption2, .bold)).foregroundStyle(Palette.warn)
            } else if let mode = table.tableTransports {
                Text("Whole table: \(mode.label)").font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
        }
        .padding(10)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
        .contentShape(Rectangle())
        .onTapGesture(perform: open)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Network: \(status.transportSet.label)")
        .accessibilityAddTraits(.isButton)
        .accessibilityAction(named: "Open System Configuration", open)
    }

    private func chip(_ name: String, icon: String, on: Bool) -> some View {
        HStack(spacing: 4) {
            Group {
                if let cg = UIArt.icon(icon) {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
                } else {
                    Image(systemName: "antenna.radiowaves.left.and.right")
                }
            }
            .frame(width: 18, height: 18)
            .saturation(on ? 1 : 0)
            .opacity(on ? 1 : 0.45)
            Text(name).font(.px(.caption2, .bold)).lineLimit(1).minimumScaleFactor(0.7)
                .foregroundStyle(on ? Palette.gold : Palette.muted)
                .strikethrough(!on, color: Palette.muted)
        }
        .padding(.horizontal, 6).padding(.vertical, 4)
        .frame(maxWidth: .infinity)
        .background(on ? Palette.ok.opacity(0.15) : Color.black.opacity(0.3), in: Capsule())
    }
}

/// Host bots: "+ ADD BOT" (class and skill) before the start, up to the 4 seats; × removes one. Bots
/// play their seat in memory with the shared bot, so a call with one phone still has a party. In PVP TOURNAMENT mode
/// the control is greyed with `HostBots.tournamentLine` (a bot takes a Raid seat; `TableHost.seatsPaused`).
struct HostBotsSection: View {
    let table: TableHost
    @State private var classID = "warrior"
    @State private var level: BotLevel = .good

    private var bots: [TablePlayer] { table.players.values.filter(\.isBot).sorted { $0.slot < $1.slot } }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(bots) { bot in
                HStack(spacing: 8) {
                    PortraitBadge(id: bot.portraitID, size: 30)
                    VStack(alignment: .leading, spacing: 1) {
                        HStack(spacing: 4) {
                            Text(bot.deviceName).font(.px(.callout, .bold)).foregroundStyle(Palette.slots[bot.slot % Palette.slots.count])
                            BotTag()
                        }
                        Text("\(table.catalog.heroClass(bot.classID)?.name ?? bot.classID) · \(bot.bot?.rawValue ?? "")")
                            .font(.px(.caption2)).foregroundStyle(Palette.muted)
                    }
                    Spacer()
                    if !table.roomStarted {
                        Button { table.removeBot(slot: bot.slot) } label: {
                            Image(systemName: "xmark").font(.px(.callout, .bold)).foregroundStyle(Palette.warn)
                                .frame(width: 32, height: 32)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Remove \(bot.deviceName)")
                    }
                }
                .padding(8)
                .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
            }
            // PVP TOURNAMENT mode: the control stays in view, greyed, with the reason (System Configuration shows this
            // section in either mode; the main view hides it in tournament mode).
            let paused = table.botAdd == .tournament || table.botAdd == .starting
            if paused {
                Text(table.botAdd == .starting ? HostBots.startingLine : HostBots.tournamentLine)
                    .font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if table.canAddBot || paused {
                HStack(spacing: 8) {
                    Picker("Class", selection: $classID) {
                        ForEach(table.catalog.classes, id: \.id) { Text($0.name).tag($0.id) }
                    }
                    .pickerStyle(.menu).tint(Palette.gold)
                    Picker("Skill", selection: $level) {
                        ForEach(BotLevel.allCases, id: \.self) { Text($0.rawValue.capitalized).tag($0) }
                    }
                    .pickerStyle(.menu).tint(Palette.gold)
                    PixelButton("+ ADD BOT", compact: true) { table.addBot(classID: classID, level: level) }
                        .accessibilityLabel("Add a bot to the table")
                }
                .font(.px(.caption))
                .disabled(paused)
            }
        }
    }
}
