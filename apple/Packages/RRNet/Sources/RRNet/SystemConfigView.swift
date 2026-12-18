import Combine
import SwiftUI

// System Configuration (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 1): what
// the cog opens on the host and the phones. Twin of Android's SystemConfig.kt.

/// The event name and table label a host shares with phones (the `tables` document's `eventName` and
/// `tableLabel`; "" there = none).
public struct TableEvent: Equatable, Sendable {
    public var eventName: String?
    public var tableLabel: String?

    public init(eventName: String? = nil, tableLabel: String? = nil) {
        self.eventName = eventName.flatMap(EventSettings.clean)
        self.tableLabel = tableLabel.flatMap(EventSettings.clean)
    }

    /// What a host with these settings shares (nothing while event mode is off).
    public init(_ settings: EventSettings) { self.init(eventName: settings.eventName, tableLabel: settings.table) }

    public var isEmpty: Bool { eventName == nil && tableLabel == nil }
}

extension DifficultyChoice {
    /// The fixed pick, nil for the players' vote.
    var raid: RaidDifficulty? {
        switch self {
        case .vote: nil
        case .easy: .easy
        case .normal: .normal
        case .hard: .hard
        }
    }

    init(_ d: RaidDifficulty?) {
        switch d {
        case nil: self = .vote
        case .easy: self = .easy
        case .normal: self = .normal
        case .hard: self = .hard
        }
    }
}

// MARK: Pieces

/// A section heading ("NETWORK", "GAME", …) over its content.
struct ConfigSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.px(size: 20, .heavy)).foregroundStyle(Palette.gold)
                .accessibilityAddTraits(.isHeader)
            content()
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel.opacity(0.55), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.gold.opacity(0.25), lineWidth: 1.5))
    }
}

/// A small label over a row of picks.
struct ConfigLabel: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.px(.caption, .bold)).foregroundStyle(Palette.muted) }
}

/// One choice in a row of picks: the pixel button, gold when selected.
struct ConfigPick: View {
    let selected: Bool
    let title: String
    var hint: String = ""
    let action: () -> Void

    var body: some View {
        Button(action: { SoundPlayer.shared.cue("ui.tap"); action() }) {
            VStack(spacing: 2) {
                Text(title).font(.px(size: 13, .heavy)).lineLimit(1).minimumScaleFactor(0.6)
                if !hint.isEmpty { Text(hint).font(.px(size: 9)).lineLimit(1).minimumScaleFactor(0.6) }
            }
            .foregroundStyle(selected ? Palette.background : Palette.text)
            .frame(maxWidth: .infinity, minHeight: 52)
            .padding(.horizontal, 4)
            // The compact pixel button (as MY CODES), with a gold face when selected (art/ui button_frame_on).
            .background { FramePanel(selected ? "button_frame_on" : "button_frame", pixelScale: 0.35) }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(hint.isEmpty ? title : "\(title), \(hint)")
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
    }
}

/// A pixel text field with a caption.
struct ConfigTextField: View {
    let label: String
    let prompt: String
    @Binding var text: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ConfigLabel(label)
            TextField(prompt, text: $text)
                .font(.px(size: 18, .bold)).foregroundStyle(Palette.gold)
                .autocorrectionDisabled()
                .padding(.horizontal, 12).padding(.vertical, 10)
                .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 8))
                .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(Palette.gold.opacity(0.4), lineWidth: 1.5))
                .onChange(of: text) { _, v in if v.count > EventSettings.maxLength { text = String(v.prefix(EventSettings.maxLength)) } }
                .accessibilityLabel(label)
        }
    }
}

/// The screen's frame: the back button, the title and the sections, in a top bar that never scrolls away
/// (2026-12-17: one standard back button). On a Mac the sheet takes the window (`ConfigLayout`) and the sections flow
/// into columns; on an iPad the screen is full screen (`ConfigPresentation`) and the sections flow into narrower
/// columns (`ConfigLayout.fullScreenColumns`: three in landscape, two in portrait); an iPhone's sheet keeps one column.
struct ConfigScreen<Content: View>: View {
    let status: DittoStatus
    /// Where the back button returns to (it says "‹ MENU", …).
    let back: BackPlace
    let onClose: () -> Void
    /// Runs when the screen goes away however it was dismissed (the back button, a drag down on an iPhone, or one of its
    /// buttons that opens another screen: MESH GRAPH, LEADERBOARD, …).
    let onDismiss: () -> Void
    @ViewBuilder let content: () -> Content
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        frame
            .onDisappear(perform: onDismiss)
            .background(Palette.background.ignoresSafeArea())
            .font(.px(.body))
            .accessibilityAction(.escape, onClose)
    }

    private var title: some View {
        Text("SYSTEM CONFIGURATION").font(.px(size: 22, .heavy)).foregroundStyle(Palette.gold)
            .lineLimit(1).minimumScaleFactor(0.6)
            .accessibilityAddTraits(.isHeader)
    }

    private var version: some View {
        Text("Ditto \(status.sdkVersion)").font(.px(.caption2)).foregroundStyle(Palette.muted)
    }

    /// Top leading in the top bar (internal for `BackButtonTests`).
    var backButton: BackButton { BackButton(place: back, escape: true, action: onClose) }

    /// One row when it fits (‹ MENU, the title, the version); else the back button and version over the title.
    private var topBar: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .center, spacing: 16) {
                backButton
                title.fixedSize()
                Spacer(minLength: 8)
                version.fixedSize()
            }
            VStack(alignment: .leading, spacing: 6) {
                HStack {
                    backButton
                    Spacer(minLength: 8)
                    version
                }
                title
            }
        }
    }

    #if os(macOS)
    private var frame: some View {
        VStack(spacing: 0) {
            topBar
                .padding(.horizontal, 20).padding(.top, 16).padding(.bottom, 10)
            ScrollView {
                ConfigColumns(spacing: 14, columns: { ConfigLayout.columns(width: $0) }) { content() }
                    .padding(.horizontal, 20).padding(.bottom, 20)
            }
        }
    }
    #else
    private var frame: some View {
        let full = ConfigPresentation.fullScreen
        let largeText = typeSize.isAccessibilitySize
        return VStack(spacing: 0) {
            topBar
                .clearsWindowControls()
                .padding(.horizontal, 20).padding(.top, full ? 4 : 20).padding(.bottom, full ? 8 : 10)
                .frame(maxWidth: full ? .infinity : 720)
            ScrollView {
                ConfigColumns(spacing: 14, columns: full ? { ConfigLayout.fullScreenColumns(width: $0, largeText: largeText) } : { _ in 1 }) {
                    content()
                }
                .padding(.horizontal, 20).padding(.bottom, full ? 12 : 20)
                .frame(maxWidth: full ? .infinity : 720)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)
            .scrollDismissesKeyboard(.interactively)
        }
    }
    #endif
}

/// The sections in columns, each into the shortest one (`ConfigLayout`), as many as the width allows.
struct ConfigColumns: Layout {
    var spacing: Double
    /// How many columns a width takes: the Mac sheet's rule unless the screen says otherwise.
    var columns: (Double) -> Int = { ConfigLayout.columns(width: $0) }

    private func arrange(_ width: Double, _ subviews: Subviews) -> (columnWidth: Double, slots: [(column: Int, y: Double)], height: Double) {
        let columns = self.columns(width)
        let columnWidth = (width - Double(columns - 1) * spacing) / Double(columns)
        let heights = subviews.map { Double($0.sizeThatFits(ProposedViewSize(width: columnWidth, height: nil)).height) }
        let placed = ConfigLayout.place(heights: heights, columns: columns, spacing: spacing)
        return (columnWidth, placed.slots, placed.height)
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = Double(proposal.width ?? 720)
        return CGSize(width: width, height: arrange(width, subviews).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let laid = arrange(Double(bounds.width), subviews)
        for (subview, slot) in zip(subviews, laid.slots) {
            subview.place(at: CGPoint(x: bounds.minX + Double(slot.column) * (laid.columnWidth + spacing), y: bounds.minY + slot.y),
                          anchor: .topLeading, proposal: ProposedViewSize(width: laid.columnWidth, height: nil))
        }
    }
}

/// Event mode on/off and the event name (and, on the host, the table label).
struct EventFields: View {
    @Binding var event: EventSettings
    var host = false

    var body: some View {
        HStack(spacing: 8) {
            ConfigPick(selected: !event.enabled, title: "OFF", hint: "no event") { event.enabled = false }
            ConfigPick(selected: event.enabled, title: "ON", hint: host ? "name this table" : "name the event") { event.enabled = true }
        }
        if event.enabled {
            ConfigTextField(label: "EVENT NAME", prompt: "DevCon 2026", text: $event.name)
            if host { ConfigTextField(label: "TABLE LABEL", prompt: "Table 4", text: $event.tableLabel) }
        }
    }
}

/// GRAPHICS: AUTO, FULL or REDUCED, applied and saved at once (`setEffects`), with what is in force now and why
/// (`GraphicsSetting.statusLine`, refreshed on every `GraphicsSetting.inputs` notification: the choice, Low Power Mode,
/// the thermal state and Reduce Motion). Words: `EffectsChoice.hint` / `footer` (Kotlin twins, same words). Android's twin
/// is the SETTINGS page's GRAPHICS section (`PlayerNavigation.kt`).
struct GraphicsSection: View {
    let note: String
    let current: EffectsChoice
    let onPick: (EffectsChoice) -> Void
    @State private var status = ""

    private var changes: AnyPublisher<Notification, Never> {
        Publishers.MergeMany(GraphicsSetting.inputs.map { $0.0.publisher(for: $0.1) })
            .receive(on: RunLoop.main).eraseToAnyPublisher()
    }

    var body: some View {
        ConfigSection(title: "GRAPHICS") {
            Text(note).font(.px(.caption2)).foregroundStyle(Palette.muted)
            HStack(spacing: 8) {
                ForEach(EffectsChoice.allCases, id: \.self) { c in
                    ConfigPick(selected: current == c, title: c.title, hint: c.hint) {
                        onPick(c)
                        status = GraphicsSetting.statusLine
                    }
                }
            }
            Text(status).font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                .onAppear { status = GraphicsSetting.statusLine }
                .onReceive(changes) { _ in status = GraphicsSetting.statusLine }
            Text(EffectsChoice.footer).font(.px(.caption2)).foregroundStyle(Palette.muted)
        }
    }
}

/// SOUND: ON/OFF and the Master, Music and Effects sliders as `− MUSIC · 60% +` lines (steps of 10), applied and saved
/// at once (`setSound`). Words: `SoundText` (Kotlin twin, same words). Android's twin is the SETTINGS page's SOUND section
/// (`PlayerNavigation.kt`).
struct SoundSection: View {
    let settings: SoundSettings
    /// The press: the touched field and its value stepped from `settings` (the value shown).
    let change: (SoundChange) -> Void

    var body: some View {
        ConfigSection(title: SoundText.section) {
            HStack(spacing: 8) {
                ConfigPick(selected: settings.on, title: SoundText.on) { change(.on(true)) }
                ConfigPick(selected: !settings.on, title: SoundText.off) { change(.on(false)) }
            }
            ForEach(SoundSlider.allCases, id: \.self) { slider in
                let name = SoundText.name(slider)
                let value = settings.value(slider)
                HStack(spacing: 8) {
                    step("−", name: name, enabled: value > 0) { change(settings.steppedChange(slider, by: -10)) }
                    Text(SoundText.row(name, value)).font(.px(size: 15, .bold)).foregroundStyle(Palette.text)
                        .frame(maxWidth: .infinity)
                        .accessibilityHidden(true)
                    step("+", name: name, enabled: value < 100) { change(settings.steppedChange(slider, by: 10)) }
                }
                .accessibilityElement(children: .combine)
                .accessibilityLabel(name)
                .accessibilityValue("\(value)%")
                .accessibilityAdjustableAction { dir in
                    switch dir {
                    case .increment: change(settings.steppedChange(slider, by: 10))
                    case .decrement: change(settings.steppedChange(slider, by: -10))
                    @unknown default: break
                    }
                }
            }
            Text(SoundText.footer).font(.px(.caption2)).foregroundStyle(Palette.muted)
        }
    }

    private func step(_ title: String, name: String, enabled: Bool, action: @escaping () -> Void) -> some View {
        ConfigPick(selected: false, title: title, action: action)
            .frame(width: 64)
            .disabled(!enabled)
            .opacity(enabled ? 1 : 0.4)
    }
}

// MARK: Phones

/// The phone's System Configuration: Network, Player (human or bot), Event, CLEAR PLAYERS FROM DEVICE,
/// and the extras. It replaces the old network sheet and the hidden BOT MODE sheet (5 taps on the title
/// still open it). Radios and the event name apply on the way back; bot mode and clearing apply at once.
struct PlayerConfigSheet: View {
    let client: TableClient
    let status: DittoStatus
    /// The connection to show (host, or Arena opponent), if any.
    let peer: HubPeer?
    let peerRole: String
    let onStartBot: (BotSettings) -> Void
    let onClearPlayers: () -> Void
    let onOpenMesh: () -> Void
    let onOpenCodes: () -> Void
    let onOpenLeaderboard: () -> Void
    /// Where the back button returns to (the Main screen, a lobby, the fight).
    let back: BackPlace
    let onClose: () -> Void

    @State private var choice: TransportSet
    private let opened: TransportSet
    @State private var event: EventSettings
    @State private var botOn: Bool
    @State private var level: BotLevel
    @State private var classID: String
    @State private var nearest: Bool
    @State private var code: String
    @State private var confirmClear = false
    @State private var exit = ConfigExit()
    @State private var effects: EffectsChoice

    init(client: TableClient, status: DittoStatus, peer: HubPeer?, peerRole: String, onStartBot: @escaping (BotSettings) -> Void,
         onClearPlayers: @escaping () -> Void, onOpenMesh: @escaping () -> Void, onOpenCodes: @escaping () -> Void,
         onOpenLeaderboard: @escaping () -> Void, back: BackPlace = .menu, onClose: @escaping () -> Void) {
        self.client = client; self.status = status; self.peer = peer; self.peerRole = peerRole
        self.onStartBot = onStartBot; self.onClearPlayers = onClearPlayers; self.onOpenMesh = onOpenMesh
        self.onOpenCodes = onOpenCodes; self.onOpenLeaderboard = onOpenLeaderboard; self.back = back; self.onClose = onClose
        opened = status.transportSet
        _choice = State(initialValue: status.transportSet)
        _event = State(initialValue: client.settings.effective.event)
        _effects = State(initialValue: client.settings.effective.effects)
        let bot = client.bot
        _botOn = State(initialValue: bot != nil)
        _level = State(initialValue: bot?.level ?? .good)
        _classID = State(initialValue: bot?.classID ?? "mage")
        _nearest = State(initialValue: bot.map { $0.joinCode == nil } ?? true)
        _code = State(initialValue: bot?.joinCode ?? client.code)
    }

    var body: some View {
        ConfigScreen(status: status, back: back, onClose: backPressed, onDismiss: { exit.dismissed(apply: apply) }) {
            ConfigSection(title: "NETWORK") {
                Text("Choose which radios this device uses to find other players. Turn some off to see how each one performs.")
                    .font(.px(.footnote)).foregroundStyle(Palette.muted)
                if client.transportsSetByHost {
                    Text("The host switched the whole table to \(status.transportSet.label). Your choice applies when you go back.")
                        .font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                }
                TransportToggles(status: status, choice: $choice)
                if let peer { PeerCard(peer: peer, title: "\(peerRole) · \(peer.deviceName)") }
            }
            GraphicsSection(note: "How many effects the duel shows. Auto uses every effect unless Low Power Mode or a hot device call for fewer. Reduce Motion always means fewer.",
                            current: effects) { c in effects = c; client.setEffects(c) }
            SoundSection(settings: client.settings.effective.sound) { client.setSound($0) }
            ConfigSection(title: "PLAYER") { player }
            ConfigSection(title: "EVENT") {
                Text("Optional. The event name goes on your Arena matches. At a table, the host's event is used.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
                EventFields(event: $event)
                if let at = client.tableEventText {
                    Text("At this table: \(at)").font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
                }
            }
            ConfigSection(title: "PRIZES") {
                Text("Your prize codes from past runs and Arena matches, and the event leaderboard.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
                HStack(spacing: 10) {
                    PixelButton("MY CODES", icon: "qrcode", compact: true, action: onOpenCodes)
                    PixelButton("LEADERBOARD", icon: "trophy", compact: true, action: onOpenLeaderboard)
                }
            }
            ConfigSection(title: "CLEAR PLAYERS") {
                Text("For shared booth devices: removes every hero on this phone, the selected hero and its saved prize codes, leaves the table or Arena match and turns bot mode off. Network and event settings stay.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
                PixelButton("CLEAR PLAYERS FROM DEVICE", icon: "trash", compact: true, tint: Palette.warn) { confirmClear = true }
                    .confirmationDialog("Clear every player from this device?", isPresented: $confirmClear, titleVisibility: .visible) {
                        Button("Clear players", role: .destructive) { onClearPlayers() }
                        Button("Cancel", role: .cancel) {}
                    } message: {
                        Text("Every hero on this device is removed and the next person starts fresh. Saved run records aren't touched.")
                    }
            }
            ConfigSection(title: "EXTRAS") {
                Text("THIS DEVICE · #\(DeviceCode.current) · \(status.mode.uppercased())").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                PixelButton("MESH GRAPH", icon: "point.3.connected.trianglepath.dotted", compact: true, action: onOpenMesh)
            }
        }
    }

    /// HUMAN or BOT; with BOT, the bot's skill, class and table (the old BOT MODE sheet).
    @ViewBuilder
    private var player: some View {
        HStack(spacing: 8) {
            ConfigPick(selected: !botOn, title: "HUMAN", hint: "a person plays") {
                botOn = false
                if client.bot != nil { client.stopBot() }
            }
            ConfigPick(selected: botOn, title: "BOT", hint: "plays by itself") { botOn = true }
        }
        if let bot = client.bot {
            Text("BOT ON · \(bot.level.title) \((client.catalog?.heroClass(bot.classID)?.name ?? bot.classID).uppercased())")
                .font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
        }
        if botOn {
            Text("This phone joins a table and plays by itself, for demos with one person. It's a real Ditto peer.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted)
            ConfigLabel("SKILL")
            HStack(spacing: 8) {
                ForEach(BotLevel.allCases, id: \.self) { l in ConfigPick(selected: level == l, title: l.title, hint: l.hint) { level = l } }
            }
            ConfigLabel("CLASS")
            HStack(spacing: 8) {
                ForEach(client.catalog?.classes ?? [], id: \.id) { c in
                    ConfigPick(selected: classID == c.id, title: c.name.uppercased(), hint: c.role) { classID = c.id }
                }
            }
            ConfigLabel("JOIN")
            HStack(spacing: 8) {
                ConfigPick(selected: nearest, title: "NEAREST", hint: "table in its lobby") { nearest = true }
                ConfigPick(selected: !nearest, title: "CODE", hint: "type it below") { nearest = false }
            }
            if !nearest {
                TextField("CODE", text: $code)
                    .font(.px(size: 26, .heavy)).foregroundStyle(Palette.gold)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.characters)
                    #endif
                    .onChange(of: code) { _, v in
                        let cleaned = String(v.uppercased().filter { $0.isLetter }.prefix(4))
                        if cleaned != v { code = cleaned }
                    }
            }
            Text("Its hero is \"Bot \(client.catalog?.heroClass(classID)?.name ?? classID)\". The phone keeps its screen on and stays a bot until you pick HUMAN.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted)
            PixelButton(client.bot == nil ? "START BOT" : "RESTART BOT", icon: "play.fill", compact: true) {
                onStartBot(BotSettings(level: level, classID: classID, joinCode: nearest ? nil : code))
                backPressed()
            }
            .disabled(!nearest && code.count != 4)
        }
    }

    /// The back button (and START BOT): the radios and the event are applied (`ConfigExit`, once), then the screen closes.
    func backPressed() { exit.back(apply: apply, close: onClose) }

    /// The radios (if changed) and the event are saved and applied; `ConfigExit` runs it once, on the back button, when
    /// the iPhone's sheet is dragged down, or when the screen goes away for another screen (MESH GRAPH, MY CODES, …).
    private func apply() {
        if choice != opened { client.setLocalTransports(choice) } // saves and updates the Ditto transport config
        client.setEvent(event)
    }
}

// MARK: Host

/// The host's System Configuration: Network (this host's radios), Game (difficulty and host bots),
/// Event (name and table label), and the extras (mesh graph, inspector with the logs and support bundle).
struct HostConfigSheet: View {
    let table: TableHost
    let bootstrap: DittoBootstrap
    let onOpenMesh: () -> Void
    let onOpenInspector: () -> Void
    let onOpenLeaderboard: () -> Void
    let onOpenClaim: () -> Void
    /// Host-only clean-up of records played only by bots (the host app wires it in; nil hides the row).
    let botRecords: BotRecordsRemoval?
    /// The shared `raidPaused` line while the Raid table takes no new seats (PVP TOURNAMENT): shown in place of the
    /// JOIN CODE, as on the main view, so staff never hand out a code that is refused (fix5 M7). nil shows the code.
    let raidPaused: String?
    /// Where the back button returns to: the menu, or the table screen (RAID / TOURNAMENT).
    let back: BackPlace
    let onClose: () -> Void

    @State private var choice: TransportSet
    private let opened: TransportSet
    @State private var event: EventSettings
    @State private var exit = ConfigExit()

    init(table: TableHost, bootstrap: DittoBootstrap, raidPaused: String? = nil, onOpenMesh: @escaping () -> Void,
         onOpenInspector: @escaping () -> Void, onOpenLeaderboard: @escaping () -> Void, onOpenClaim: @escaping () -> Void,
         botRecords: BotRecordsRemoval? = nil, back: BackPlace = .menu, onClose: @escaping () -> Void) {
        self.table = table; self.bootstrap = bootstrap; self.raidPaused = raidPaused
        self.onOpenMesh = onOpenMesh; self.onOpenInspector = onOpenInspector
        self.onOpenLeaderboard = onOpenLeaderboard; self.onOpenClaim = onOpenClaim; self.botRecords = botRecords; self.back = back; self.onClose = onClose
        opened = bootstrap.status.transportSet
        _choice = State(initialValue: bootstrap.status.transportSet)
        _event = State(initialValue: table.settings.effective.event)
    }

    private var choiceNow: DifficultyChoice { table.settings.effective.difficulty }

    var body: some View {
        ConfigScreen(status: bootstrap.status, back: back, onClose: backPressed, onDismiss: { exit.dismissed(apply: apply) }) {
            ConfigSection(title: "NETWORK") {
                Text("Choose which radios this host uses to find players. Turn some off to see how each one performs.")
                    .font(.px(.footnote)).foregroundStyle(Palette.muted)
                if table.touring {
                    Text("The transport tour is running (the whole table changes every \(TableHost.secondsPerMode) s); going back with a change stops it.")
                        .font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                } else if let mode = table.tableTransports {
                    Text("Whole table: \(mode.label)").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                }
                TransportToggles(status: bootstrap.status, choice: $choice)
            }
            GraphicsSection(note: "How many effects the booth's live match shows. Auto uses every effect unless Low Power Mode or a hot device call for fewer. Reduce Motion always means fewer.",
                            current: table.settings.effective.effects) { table.setEffects($0) }
            SoundSection(settings: table.settings.effective.sound) { table.setSound($0) }
            ConfigSection(title: "GAME") {
                ConfigLabel("DIFFICULTY")
                HStack(spacing: 8) {
                    ForEach(DifficultyChoice.allCases, id: \.self) { c in
                        ConfigPick(selected: choiceNow == c, title: c.title,
                                   hint: c.raid.map { table.catalog.reviveText($0) } ?? "majority wins") { table.setDifficultyChoice(c) }
                    }
                }
                Text(difficultyNote).font(.px(.caption, .bold))
                    .foregroundStyle(table.pendingDifficulty != nil ? Palette.warn : Palette.muted)
                if table.botFactory != nil {
                    ConfigLabel("HOST BOTS")
                    Text("Bots play empty seats, so a call with one phone still has a party. Lobby only.")
                        .font(.px(.caption2)).foregroundStyle(Palette.muted)
                    HostBotsSection(table: table)
                }
            }
            ConfigSection(title: "EVENT") {
                Text("Optional labels: phones show \"Table 4 · DevCon\" in the lobby, and later run records carry them. Tables find each other the same way either way.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
                EventFields(event: $event, host: true)
                if table.roomStarted && (TableEvent(event) != table.sharedEvent || table.eventPending) {
                    Text("A raid is on: phones see the change when the table is back in the lobby.")
                        .font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
                }
            }
            ConfigSection(title: "PRIZES") {
                Text("The event leaderboard, and prize claims: scan or type a player's code, mark it claimed.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
                HStack(spacing: 10) {
                    PixelButton("LEADERBOARD", icon: "trophy", compact: true, action: onOpenLeaderboard)
                    PixelButton("CLAIM", icon: "qrcode.viewfinder", compact: true, action: onOpenClaim)
                }
                if let botRecords { BotRecordsRow(removal: botRecords) }
            }
            ConfigSection(title: "EXTRAS") {
                Text("\(raidPaused ?? "JOIN CODE \(table.joinCode)") · table \(TableHost.eventID):\(table.tableNo) · #\(DeviceCode.current)")
                    .font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
                HStack(spacing: 10) {
                    PixelButton("MESH GRAPH", icon: "point.3.connected.trianglepath.dotted", compact: true, action: onOpenMesh)
                    PixelButton("LOGS & SUPPORT", icon: "sidebar.right", compact: true, action: onOpenInspector)
                        .accessibilityLabel("Open the inspector: app information, logs and the support bundle")
                }
            }
        }
    }

    private var difficultyNote: String {
        if let pending = table.pendingDifficulty {
            return "From the next run: \(DifficultyChoice(pending).title). This run stays \(table.difficulty.title)."
        }
        if let locked = table.lockedDifficulty {
            return "Fixed at \(locked.title): the phones' votes don't count until you pick PLAYERS VOTE."
        }
        return "Players vote on their phones; the majority wins, a tie goes to the easier. Now: \(table.difficulty.title)."
    }

    /// The back button: the radios and the event are applied (`ConfigExit`, once), then the screen closes.
    func backPressed() { exit.back(apply: apply, close: onClose) }

    /// The radios (if changed) and the event are saved and applied; `ConfigExit` runs it once, on the back button (and
    /// Escape, which presses it) or when the screen goes away for another screen (MESH GRAPH, LEADERBOARD, CLAIM, LOGS).
    /// Neither the iPad's full screen nor the Mac's sheet can be dismissed by a tap outside.
    private func apply() {
        if choice != opened {
            table.setTour(false, bootstrap: bootstrap)
            choice.save()
            Task { await bootstrap.setTransports(choice) }
        }
        table.setEvent(event)
    }
}
