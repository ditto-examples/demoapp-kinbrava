import SpriteKit
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

/// The duel (the Arena, a tournament fight, a watched tournament match) as one SpriteKit scene (plan 2026-12-04 Task 9;
/// spec section 3). It draws what the SwiftUI `ArenaDuelView` drew, in the same one column, top to bottom: the Message card,
/// the arena backdrop with the opponent(s), the hand, and the party with the power gauge, at the sizes `ArenaDuelLayout`
/// gives, with the same words from the same sources. Input (DuelScene+Input.swift) is the SwiftUI drag's, shared by touch
/// and the mouse. Hosted by `DuelSceneView`.
///
/// - **Nodes** are built in `layout(size:fontScale:)` (and when the hand, the party's looks or the cast of heroes change);
///   `refresh()`, run every frame, only sets a node's property when its value changed.
/// - **Names** for tests and later tasks: `"message"`, `"backdrop"`, `"clock"`, `"opponent.<slot>"`, `"hand.<index>"`,
///   `"member.<slot>"`, `"watchRow"`. 1v1 slots are `mySlot` / `opponentSlot` (Arena 0 and 1); the look-only 2v2 mock's
///   other opponents are 2, 3…, its teammates after them.
/// - **Text** grows with the platform's text scale up to `fightTextCap` (1.3), the Message card's up to 1.15.
/// - **Effects (Task 10, DuelScene+Fx.swift):** the shared module's bolts, bursts and pops on `fxOverlay` (unclipped, over
///   everything), the pulses, HP slides, gauge and card motion on their cards; Reduce Motion is the module's reduced level
///   (`MotionPreference`). **VoiceOver (DuelAccessibility.swift):** elements on the hosting view from the node frames.
@MainActor
final class DuelScene: SKScene {
    /// The text caps (global constraints): the fight's and the Message card's.
    static let fightTextCap: CGFloat = 1.3
    static let messageTextCap: CGFloat = 1.15

    var model: any DuelModel {
        didSet {
            guard model !== oldValue else { return }
            // The press belongs to the old model: end its aim there, not on the new one.
            if let p = press, p.dragging { oldValue.endAim() }
            press = nil
            selected = nil
            // The old model's pending observation is forgotten (a late change of it is ignored): observe the new one.
            dirty.restart()
            builtKeys = nil
        }
    }
    var table: TableClient { didSet { if table !== oldValue { dirty.restart(); builtKeys = nil } } }
    var tablet: Bool { didSet { if tablet != oldValue { relayout() } } }
    /// While watching: "Watching: {a} against {b}" in the hand's place.
    var watchRow: String? { didSet { if watchRow != oldValue { dirty.set() } } }
    /// The player screen's arrangement (`tight` gives the hand shorter cards).
    var playerLayout = PlayerLayout(CGSize(width: 390, height: 844)) { didSet { if playerLayout != oldValue { relayout() } } }

    /// The scales in force: the fight's and the Message card's (each the platform's text scale, capped).
    private(set) var fightTextScale: CGFloat = 1
    private(set) var messageTextScale: CGFloat = 1
    private var fontScale: CGFloat = 1
    private(set) var laidOutSize: CGSize = .zero

    // Layers. `content` is rebuilt on layout (and shaken by the effects); `fxOverlay` holds the effects' node pool, unclipped
    // over everything (controller ruling for Task 10: a clipped stage would hide my bolt over the hand).
    let content = SKNode()
    let fxOverlay = SKNode()
    /// The effects (Task 10): the engine, its node pool on `fxOverlay`, Reduce Motion and their per-match state.
    lazy var effects = DuelSceneFx(layer: fxOverlay)
    /// VoiceOver's elements on the hosting view (made when the scene is presented).
    var accessibility: DuelAccessibility?

    // Built nodes.
    private(set) var messageNode: MessageCardNode?
    private(set) var clockNode: ClockNode?
    private var backdropNode: SKNode?
    var opponentNodes: [(slot: Int, index: Int, node: OpponentCardNode)] = []
    private(set) var handNodes: [HandCardNode] = []
    private var handLayer = SKNode()
    var partyLayer = SKNode()
    var memberNodes: [MemberCardNode] = []
    private var watchLabel: PixelLabel?
    /// Each hero card on screen by slot, in scene points (drops, taps, VoiceOver's frames).
    var heroFrames: [Int: CGRect] = [:]
    var geometry = Geometry()
    private var builtKeys: Keys?
    private var lastIncomingRead: TimeInterval = 0
    private var incomingCache: RaidCard?

    /// Set when anything the last full refresh read may have changed: by Observation (in the model's `willSet`), by input,
    /// and by the per-frame checks of what moves with time alone (the countdown's second, INCOMING!'s freshness).
    let dirty = DirtyFlag()
    /// A full refresh at least this often even with no change seen (a source that changes without Observation).
    var safetyInterval: TimeInterval = 0.5
    private var lastFullRefresh: TimeInterval = 0
    /// The countdown's end and its whole seconds as last shown (the Message card changes once a second).
    private var countdownUntil: Date?
    private var countdownSecs: Int?

    /// `model.teams` as read once per frame (a tournament client builds it on each read).
    var teamsNow: DuelTeams?

    // Input state (DuelScene+Input.swift).
    /// 1v1: the card picked by a tap (tap the opponent to cast it).
    var selected: UInt32? { didSet { if selected != oldValue { dirty.set() } } }
    /// A press change refreshes only what the press shows (`pressRefresh`): a drag's moves rebuild no VoiceOver element and
    /// read no effect inputs.
    var press: Press? { didSet { pressDirty = true } }

    /// iOS draws the duel at 60 fps, or at 30 at the reduced effects level (`MotionPreference`: GRAPHICS, Low Power Mode,
    /// heat, Reduce Motion), except while a finger holds a card, so a drag stays smooth (`DuelRenderView`).
    var wantsFullFrameRate: Bool { !effects.motion.reduced || press != nil }
    private var pressDirty = false
    #if canImport(UIKit)
    /// The one touch a press follows (a second finger is ignored).
    weak var tracked: UITouch?
    #endif

    struct Press {
        var start: CGPoint
        var startTime: TimeInterval
        /// The hand card pressed (index), or the opponent card pressed (by slot: a tap casts the picked card).
        var cardIndex: Int?
        /// The pressed hand card's wire id: a new hand moves `cardIndex` to that card's new place (`followHand`).
        var cardID: UInt32?
        var opponentSlot: Int?
        var dragging = false
        /// The press went 8 pt or more from where it started (a press on the opponent is then no tap).
        var moved = false
        var translation: CGVector = .zero
        var samples: [(time: TimeInterval, point: CGPoint)] = []
        var hovered: Int?
    }

    /// Where the column's parts are (y down from the top, scene points).
    struct Geometry {
        var x0: CGFloat = 0, column: CGFloat = 0
        var messageH: CGFloat = 0, backdropTop: CGFloat = 0, backdropH: CGFloat = 0
        var handTop: CGFloat = 0, handH: CGFloat = 0, partyTop: CGFloat = 0, partyH: CGFloat = 0
        var cardMaxWidth: CGFloat = 0, cardMaxHeight: CGFloat = 0, large = false
    }

    /// What, when it changes, rebuilds part of the scene: the whole column (its split, the cast of heroes), the hand, the party.
    private struct Keys: Equatable {
        var column: String
        var hand: [UInt32]
        var party: [MemberCardNode.Look]
    }

    init(model: any DuelModel, table: TableClient, tablet: Bool, watchRow: String? = nil) {
        self.model = model
        self.table = table
        self.tablet = tablet
        self.watchRow = watchRow
        super.init(size: CGSize(width: 1, height: 1))
        scaleMode = .resizeFill
        anchorPoint = CGPoint(x: 0, y: 1) // (0, 0) is the top-left corner; y runs negative downwards
        // Opaque, in the screen's own flat colour (every duel sits on `ArenaBackground`), so the view under it is never
        // blended with the SwiftUI screen (iOS draws it through `DuelRenderView`, an opaque Metal view).
        backgroundColor = SKColor(ArenaBackground.color)
        isUserInteractionEnabled = true
        addChild(content)
        fxOverlay.zPosition = 60
        addChild(fxOverlay)
        _ = effects // the pool is built once, here
        effects.onLevelChange = { [weak self] in self?.dirty.set() }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The scene's change flag, set from Observation's `onChange` (any thread, though the models change on the main one).
    final class DirtyFlag: @unchecked Sendable {
        private let lock = NSLock()
        private var value = true
        private var observing = false
        private var generation = 0
        func set() { lock.lock(); value = true; lock.unlock() }
        func take() -> Bool { lock.lock(); defer { lock.unlock() }; let v = value; value = false; return v }
        /// The observation's generation when none is pending (one is then registered); nil while one still waits.
        func beginObserving() -> Int? {
            lock.lock(); defer { lock.unlock() }
            if observing { return nil }
            observing = true
            return generation
        }
        /// A change seen by the observation of `generation`; one of an older generation (an old model's) is ignored.
        func changed(_ gen: Int) { lock.lock(); if gen == generation { value = true; observing = false }; lock.unlock() }
        /// A new model or table: forget the pending observation and refresh.
        func restart() { lock.lock(); generation += 1; observing = false; value = true; lock.unlock() }
    }

    // MARK: Layout

    /// Lays the column out for `size` at the platform's text scale (`fontScale`, capped here). A press in progress is
    /// cancelled (a rotation, a fold, a Mac window resize mid-drag: `endAim()`, no cast), as the SwiftUI duel did.
    func layout(size: CGSize, fontScale: CGFloat) {
        cancelPress()
        self.fontScale = fontScale
        fightTextScale = min(fontScale, Self.fightTextCap)
        messageTextScale = min(fontScale, Self.messageTextCap)
        laidOutSize = size
        rebuild()
        dirty.set() // the next frame refreshes under Observation again
    }

    override func didMove(to view: SKView) {
        super.didMove(to: view)
        if accessibility?.view !== view { accessibility = DuelAccessibility(view: view) }
        dirty.set()
    }

    /// The platform's text scale changed (Dynamic Type): lay out again at the new capped scales.
    func set(fontScale: CGFloat) {
        guard abs(fontScale - self.fontScale) > 0.001 else { return }
        self.fontScale = fontScale
        fightTextScale = min(fontScale, Self.fightTextCap)
        messageTextScale = min(fontScale, Self.messageTextCap)
        relayout()
    }

    private func relayout() {
        guard laidOutSize.width > 0 else { return }
        layout(size: laidOutSize, fontScale: fontScale)
    }

    override func didChangeSize(_ oldSize: CGSize) {
        super.didChangeSize(oldSize)
        guard size.width > 1, size.height > 1, size != laidOutSize else { return }
        layout(size: size, fontScale: fontScale)
    }

    override func update(_ currentTime: TimeInterval) {
        let dt = effects.lastUpdate.map { currentTime - $0 } ?? 0
        effects.lastUpdate = currentTime
        refresh(dt: max(0, dt))
    }

    private var opponents: [ArenaOpponent] { [model.opponent].compactMap { $0 } + model.otherOpponents }

    private func columnKey() -> String {
        let m = model
        var key = "\(m.spectating)|\(watchRow != nil)|\(m.me != nil)|\(m.stage.id)|"
        if let t = teamsNow {
            key += "t" + t.opponents.map { "\($0.slot)" }.joined(separator: ",") + "/" + t.party.map { "\($0.slot)" }.joined(separator: ",")
            key += "|\(t.opponentTeam)|\(t.partyTeam)"
        } else {
            key += "o\(opponents.count)|m\(m.teammates.count)"
        }
        return key
    }

    private func keys(_ members: [Member]) -> Keys {
        Keys(column: columnKey(), hand: model.spectating ? [] : (model.me?.hand ?? []), party: members.map(\.look))
    }

    /// Builds every node for the current size and model.
    private func rebuild() {
        retireHand(handNodes, next: model.spectating ? [] : (model.me?.hand ?? []))
        content.removeAllChildren()
        opponentNodes = []; handNodes = []; memberNodes = []; heroFrames = [:]
        messageNode = nil; clockNode = nil; watchLabel = nil; backdropNode = nil
        let size = laidOutSize
        guard size.width > 0, size.height > 0 else { return }
        let m = model
        teamsNow = m.teams
        let gap = CGFloat(ArenaDuelLayout.gapDp)
        let messageCardH = MessageCardNode.height(scale: messageTextScale)
        let messageH = messageCardH + 3
        let messageScale = max(1, Double(messageCardH) / Double(FightMessage.Layout.cardHeight))
        let d = ArenaDuelLayout.of(widthDp: Int(size.width), heightDp: Int(size.height), messageScale: messageScale,
                                   fontScale: Double(fightTextScale), tight: playerLayout.tight,
                                   partySize: teamsNow?.party.count ?? (1 + m.teammates.count), fillWidth: tablet)
        let split = d.split
        var g = Geometry()
        g.column = CGFloat(d.columnWidth)
        g.x0 = ((size.width - g.column) / 2).rounded(.down)
        g.messageH = messageH
        g.backdropTop = messageH + gap
        g.backdropH = max(0, size.height - messageH - 3 * gap - CGFloat(split.actions + split.hand + split.party))
        g.handTop = g.backdropTop + g.backdropH + gap + CGFloat(split.actions)
        g.handH = CGFloat(split.hand)
        g.partyTop = g.handTop + g.handH + gap
        g.partyH = CGFloat(split.party)
        g.cardMaxWidth = CGFloat(d.cardMaxWidth)
        g.cardMaxHeight = CGFloat(d.cardMaxHeight)
        g.large = d.large
        geometry = g

        let message = MessageCardNode(width: g.column, scale: messageTextScale)
        message.position = CGPoint(x: g.x0, y: 0)
        content.addOrdered(message)
        messageNode = message

        buildBackdrop(m, g)

        handLayer = SKNode()
        handLayer.name = "handLayer"
        handLayer.zPosition = 20 // a dragged card passes over the arena, not under
        content.addOrdered(handLayer)
        buildHand(g)

        partyLayer = SKNode()
        partyLayer.position = CGPoint(x: g.x0, y: -g.partyTop)
        partyLayer.zPosition = 5
        content.addOrdered(partyLayer)
        buildParty(g)

        let members = partyMembers()
        builtKeys = keys(members)
        effects.engine.units(textScale: Float(fightTextScale))
        effects.spring = nil
        refreshValues(members)
    }

    private func buildBackdrop(_ m: any DuelModel, _ g: Geometry) {
        let compact = g.backdropH < 210
        let large = g.large && g.backdropH >= 240
        let narrow = g.column < 560
        let backdrop = BackdropNode(wing: m.stage.wing, size: CGSize(width: g.column, height: g.backdropH), clip: true, name: "backdrop")
        backdrop.position = CGPoint(x: g.x0, y: -g.backdropTop)
        content.addOrdered(backdrop)
        backdropNode = backdrop
        let clock = ClockNode(stageName: m.stage.name, width: g.column, scale: fightTextScale)
        clock.zPosition = 20
        backdrop.inside.addOrdered(clock)
        clockNode = clock

        // The opponent(s), standing at the bottom of the arena.
        var cards: [(slot: Int, index: Int, node: OpponentCardNode)] = []
        let bottomPad: CGFloat = compact ? 6 : 12
        if let teams = teamsNow {
            let n = CGFloat(max(1, teams.opponents.count))
            let maxW: CGFloat = large ? 420 : 360
            let w = min(maxW, (g.column - 16 - 8 * (n - 1)) / n)
            let row = w * n + 8 * (n - 1)
            var x = (g.column - row) / 2
            for (i, o) in teams.opponents.enumerated() {
                let card = OpponentCardNode(width: w, compact: compact || narrow, large: large && !narrow, scale: fightTextScale)
                cards.append((o.slot, i, card))
                card.position = CGPoint(x: x, y: -(g.backdropH - bottomPad - card.height))
                x += w + 8
            }
            // The other team's name over them.
            let size = 12 * fightTextScale
            let caption = ArtLabel(.bold, size, DuelColors.text, .center)
            caption.fit(teams.opponentTeam, size: size, maxWidth: g.column - 16, minScale: 0.6, weight: .bold)
            let top = cards.map { -$0.node.position.y }.min() ?? g.backdropH
            caption.position = CGPoint(x: g.column / 2, y: -(top - 2 - DuelType.lineHeight(size, .bold) / 2))
            caption.zPosition = 10
            backdrop.inside.addOrdered(caption)
        } else {
            let list = opponents
            if list.count <= 1 {
                let w = min(large ? 520 : 360, g.column - 24)
                let card = OpponentCardNode(width: w, compact: compact, large: large, scale: fightTextScale)
                card.position = CGPoint(x: (g.column - w) / 2, y: -(g.backdropH - bottomPad - card.height))
                cards.append((m.opponentSlot, 0, card))
            } else {
                let n = CGFloat(list.count)
                let w = min(large ? 420 : 360, (g.column - 16 - 8 * (n - 1)) / n)
                let row = w * n + 8 * (n - 1)
                var x = (g.column - row) / 2
                for i in list.indices {
                    let card = OpponentCardNode(width: w, compact: compact || narrow, large: large && !narrow, scale: fightTextScale)
                    card.position = CGPoint(x: x, y: -(g.backdropH - bottomPad - card.height))
                    cards.append((i == 0 ? m.opponentSlot : m.opponentSlot + i, i, card))
                    x += w + 8
                }
            }
        }
        for c in cards {
            c.node.name = "opponent.\(c.slot)"
            c.node.zPosition = 1
            backdrop.inside.addOrdered(c.node)
            // Only the part on screen takes taps and drops (the arena clips the card).
            let arena = CGRect(x: g.x0, y: -g.backdropTop - g.backdropH, width: g.column, height: g.backdropH)
            heroFrames[c.slot] = CGRect(x: g.x0 + c.node.position.x, y: -g.backdropTop + c.node.position.y - c.node.height,
                                        width: c.node.width, height: c.node.height).intersection(arena)
        }
        opponentNodes = cards
    }

    /// The hand: a row of up to four cards, 6 pt above and below; while watching, who is watched in its place.
    private func buildHand(_ g: Geometry) {
        retireHand(handNodes, next: model.spectating ? [] : (model.me?.hand ?? []))
        handLayer.removeAllChildren()
        handNodes = []
        watchLabel = nil
        let m = model
        if m.spectating {
            let size = PixelFont.size(.callout) * fightTextScale
            let label = DuelType.label(.bold, size, DuelColors.text, .center)
            label.name = "watchRow"
            label.numberOfLines = 2
            label.lineBreakMode = .byWordWrapping
            label.preferredMaxLayoutWidth = g.column
            fitWatchRow(label, watchRow ?? "")
            label.position = CGPoint(x: g.x0 + g.column / 2, y: -(g.handTop + g.handH / 2))
            handLayer.addOrdered(label)
            watchLabel = label
            return
        }
        guard let catalog = m.catalogCards, let hand = m.me?.hand else { return }
        let cards = hand.compactMap { catalog.card($0)?.duelFace(solo: teamsNow == nil) }
        guard !cards.isEmpty else { return }
        let n = CGFloat(cards.count)
        let gap = CGFloat(ArenaDuelLayout.cardGapDp)
        let w = min(g.cardMaxWidth, (g.column - gap * (n - 1)) / n)
        let minH = min(playerLayout.cardMinHeight, g.cardMaxHeight)
        let h = max(minH, min(g.cardMaxHeight, g.handH - 12))
        let row = w * n + gap * (n - 1)
        var x = g.x0 + (g.column - row) / 2
        for (i, card) in cards.enumerated() {
            let node = HandCardNode(card: card, size: CGSize(width: w, height: h), scale: fightTextScale)
            node.name = "hand.\(i)"
            node.restPosition = CGPoint(x: x + w / 2, y: -(g.handTop + (g.handH - h) / 2 + h))
            node.position = node.restPosition
            handLayer.addOrdered(node)
            handNodes.append(node)
            x += w + gap
        }
    }

    /// The watch row: two lines at most, shrunk (not under 70 %) when the text is longer than two lines' width.
    private func fitWatchRow(_ label: PixelLabel, _ text: String) {
        let size = PixelFont.size(.callout) * fightTextScale
        let w = DuelType.width(text, size, .bold)
        let column = geometry.column
        label.fontSize = w > 2 * column ? max(size * 0.7, size * 2 * column / w * 0.95) : size
        label.text = text
    }

    // MARK: Refresh

    /// Called every frame. Moves what changes with time alone (the clock, the effects, the countdown and INCOMING!
    /// checks), and runs the full refresh only when something it reads changed (`dirty`), at most every frame and at least
    /// every `safetyInterval`. So a frame with no change builds no string, no struct and sets no node. `dt` steps the effects
    /// (0: draw them as they are).
    func refresh(dt: TimeInterval = 0) {
        guard laidOutSize.width > 0 else { return }
        let now = Date.timeIntervalSinceReferenceDate
        tick(now)
        let due = now - lastFullRefresh >= safetyInterval
        if dirty.take() || due {
            lastFullRefresh = now
            pressDirty = false
            if let gen = dirty.beginObserving() {
                withObservationTracking { fullRefresh() } onChange: { [dirty] in dirty.changed(gen) }
            } else {
                fullRefresh()
            }
        } else if pressDirty {
            pressDirty = false
            pressRefresh()
        }
        fxTick(dt)
    }

    /// The per-frame part: no allocation, and each node set is guarded by its own change check.
    private func tick(_ now: TimeInterval) {
        let m = model
        clockNode?.set(secondsLeft: m.isLive ? m.secondsLeft : nil)
        if let until = countdownUntil {
            let secs = Int((until.timeIntervalSinceReferenceDate - now).rounded(.up))
            if secs != countdownSecs { dirty.set() }
        }
        // INCOMING! goes stale 500 ms after the opponent's last aim: re-read 10 times a second, as the SwiftUI timeline did.
        if now - lastIncomingRead >= 0.1 {
            lastIncomingRead = now
            let card = m.incomingWarning
            if card?.wireID != incomingCache?.wireID { incomingCache = card; dirty.set() }
        }
    }

    /// Brings the nodes up to the model: rebuilds the part whose shape changed (the column, the hand, the party), then
    /// sets what changed.
    private func fullRefresh() {
        teamsNow = model.teams
        let members = partyMembers()
        let k = keys(members)
        if let built = builtKeys, built != k {
            if built.column != k.column {
                cancelPress()
                rebuild()
                return
            }
            if built.hand != k.hand {
                // Game sound: each card that enters the hand; not a whole new hand (the first after a reset or a new match).
                if !model.spectating, built.hand.contains(where: k.hand.contains) {
                    for id in k.hand where !built.hand.contains(id) { SoundPlayer.shared.cue("ui.card.draw") }
                }
                followHand(k.hand)
                if let s = selected, !k.hand.contains(s) { selected = nil }
                effects.spring = nil
                buildHand(geometry)
            }
            if built.party != k.party { buildParty(geometry) }
            builtKeys = k
        } else if builtKeys == nil {
            rebuild()
            return
        }
        refreshValues(members)
    }

    /// A new hand mid-press (a tournament's arrives 100–300 ms after a cast): the press follows its card to its new place,
    /// and ends with no cast only if that card left the hand (as Cocos keeps `draggingCard` by id). Final review I2.
    private func followHand(_ hand: [UInt32]) {
        guard var p = press, let id = p.cardID, let old = p.cardIndex else { return }
        if hand.indices.contains(old), hand[old] == id { return }
        guard let index = hand.firstIndex(of: id) else { cancelPress(); return }
        p.cardIndex = index
        press = p
    }

    private func refreshValues(_ members: [Member]) {
        let m = model
        refreshMessage(m)
        clockNode?.set(secondsLeft: m.isLive ? m.secondsLeft : nil)
        refreshOpponents(m)
        refreshHand(m)
        for node in memberNodes {
            guard let member = members.first(where: { $0.slot == node.slot }) else { continue }
            node.set(hp: member.hp, maxHp: member.maxHp, ring: dropRingColor(slot: member.slot), dimmed: member.dimmed,
                     aims: teamsNow.map { aims(at: member.slot, $0) } ?? [])
        }
        if let watchLabel, let row = watchRow, watchLabel.text != row { fitWatchRow(watchLabel, row) }
        fxRefresh(members)
        accessibilityRefresh()
    }

    /// The Message card: the countdown ("Lava Bridge — 3", or the tournament's "Starting in 3"), the watched match's line,
    /// or the newer of the last hit on me and my last cast, then how to cast. As `ArenaDuelView.message`.
    private func refreshMessage(_ m: any DuelModel) {
        guard let node = messageNode else { return }
        let stage = m.stage
        countdownUntil = m.countdownUntil
        countdownSecs = nil
        if let until = countdownUntil {
            let secs = Int(until.timeIntervalSinceNow.rounded(.up))
            countdownSecs = secs
            let lines = m.countdownLine.map { [stage.name, $0.replacingOccurrences(of: "{n}", with: "\(max(1, secs))")] }
                ?? ArenaMessage.lines(phase: .countdown, stage: stage, countdownS: secs, opponentName: nil, lastLine: nil)
            node.set(lines: lines, firstColor: DuelColors.gold, accent: DuelColors.gold)
        } else if m.spectating {
            node.set(lines: [m.watchLine ?? stage.name], firstColor: m.isLive ? DuelColors.text : DuelColors.gold, accent: DuelColors.amber)
        } else {
            let hit = m.lastHitTaken
            let newest = ArenaFeedback.newest(hit: hit, result: m.lastResult, seq: \.seq)
            let isHit = newest != nil && newest == hit
            let color = newest.map { isHit ? DuelColors.warn : ($0.good ? DuelColors.gold : DuelColors.warn) } ?? DuelColors.muted
            node.set(lines: ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0,
                                               opponentName: teamsNow?.opponentTeam ?? m.opponent?.name,
                                               lastLine: newest?.text, selected: selected != nil),
                     firstColor: color, accent: DuelColors.amber)
        }
    }

    /// INCOMING!'s card as `tick` last read it.
    private func incoming(_ m: any DuelModel) -> RaidCard? { incomingCache }

    private func refreshOpponents(_ m: any DuelModel) {
        if let teams = teamsNow {
            let me = teams.party.first { $0.isMe }?.slot
            for c in opponentNodes {
                guard let o = teams.opponents.first(where: { $0.slot == c.slot }) else { continue }
                let look = OpponentLook(name: o.name, classID: o.classID, portraitID: o.portraitID, hp: o.hp, maxHp: o.maxHp,
                                        glow: o.glowing ? o.weakness : nil, knockedOut: o.knockedOut, shielded: o.shielded,
                                        tag: o.effects.isEmpty ? (o.guarded ? teams.guardedChip : nil) : o.effects + (o.guarded ? " · " + teams.guardedChip : ""))
                let aimsAtMe = me != nil && teams.aims.contains { $0.caster == o.slot && $0.target == me }
                let card = aimsAtMe ? incoming(m) : nil
                let ring = dropRingColor(slot: o.slot) ?? card.map { SKColor($0.element?.color ?? Palette.gold) }
                c.node.set(look, incoming: card, ring: ring)
                let a: CGFloat = o.knockedOut ? 0.55 : 1
                if c.node.alpha != a { c.node.alpha = a }
                c.node.aims.set(aims(at: o.slot, teams))
            }
        } else {
            let list = opponents
            for c in opponentNodes {
                let o = list.indices.contains(c.index) ? list[c.index] : nil
                let card = c.index == 0 && (m.opponent?.incomingCard ?? 0) != 0 ? incoming(m) : nil
                // A picked card: the target ring's pulse at full level (DuelScene+Fx); a steady gold outline when reduced.
                let picked = selected != nil && effects.engine.level == .reduced
                let ring = picked ? DuelColors.gold : card.map { SKColor($0.element?.color ?? Palette.gold) }
                c.node.set(o.map(OpponentLook.init), incoming: card, ring: ring)
            }
        }
    }

    /// Every aim at the hero in `slot`: the caster's portrait in the card's element colour, brighter as the drag goes further.
    private func aims(at slot: Int, _ teams: DuelTeams) -> [DuelAimBadge] {
        teams.aims.filter { $0.target == slot }.compactMap { aim in
            guard let caster = teams.hero(aim.caster) else { return nil }
            return DuelAimBadge(caster: aim.caster, portraitID: caster.portraitID,
                                color: model.catalogCards?.card(aim.card)?.element?.color ?? Palette.gold, progress: aim.progress)
        }
    }

    /// The cards' looks; where they stand (the lift, the drag, the spring-back) is set every frame (`placeHand`).
    private func refreshHand(_ m: any DuelModel) {
        guard !handNodes.isEmpty else { return }
        let power = Double(m.me?.powerMilli ?? 0) / 1000
        let glow = m.opponent?.glow
        let dragged = press?.dragging == true ? press?.cardIndex : nil
        for (i, node) in handNodes.enumerated() {
            let card = node.card
            let lifted = selected == card.wireID || dragged == i
            node.set(affordable: Double(card.cost) <= power + 0.001, lifted: lifted, glowMatch: card.element != nil && glow == card.element)
            let z: CGFloat = dragged == i ? 50 : (lifted ? 5 : CGFloat(i) * 0.01)
            if node.zPosition != z { node.zPosition = z }
        }
        placeHand(dt: 0)
    }

    /// A press-only change (a drag moving, a press starting or ending with nothing else changed): the drop rings, the
    /// hand's looks and the dragged card. No VoiceOver rebuild and no effect inputs (a full refresh does those).
    private func pressRefresh() {
        let m = model
        refreshOpponents(m)
        refreshHand(m)
        for node in memberNodes { node.set(ring: dropRingColor(slot: node.slot)) }
    }

    /// While a card is dragged (2v2): every hero it may land on in gold, the one under the finger brighter, or in the warning
    /// colour when it may not land there (the module's drop ring, `FxEngine.pulse(.dropRing)`). Nil: no ring.
    func dropRingColor(slot: Int) -> SKColor? {
        guard teamsNow != nil, let p = press, p.dragging, let i = p.cardIndex, handNodes.indices.contains(i) else { return nil }
        let ok = model.canTarget(card: handNodes[i].card.wireID, slot: slot)
        let style = FxEngine.pulse(.dropRing, clock: effects.engine.clock, level: effects.engine.level, rgb: 0, hovered: p.hovered == slot,
                                   allowed: ok)
        guard style.visible else { return nil }
        return FxColor.of(style.rgb).withAlphaComponent(FxColor.alpha(style.alpha))
    }

    /// The hero whose card is under `point` (scene points): an opponent or a party card, by slot.
    func heroSlot(at point: CGPoint) -> Int? {
        if let teams = teamsNow {
            let slots = Set(teams.all.map(\.slot))
            return heroFrames.first { slots.contains($0.key) && $0.value.contains(point) }?.key
        }
        return heroFrames.first { $0.value.contains(point) }?.key
    }

    /// The centre of the hero card in `slot`.
    func anchor(slot: Int) -> CGPoint? { heroFrames[slot].map { CGPoint(x: $0.midX, y: $0.midY) } }
}
