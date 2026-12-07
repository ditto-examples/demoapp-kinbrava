import SpriteKit
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

/// One VoiceOver element of the duel (plan 2026-12-04 Task 10, decision 8), as the SwiftUI duel had it: its label, hint and
/// traits, its frame in scene points, its custom actions ("Cast", "Cast {card} on {name}") and what activating it does.
struct DuelAXItem {
    struct Traits: OptionSet {
        let rawValue: Int
        static let button = Traits(rawValue: 1)
        static let selected = Traits(rawValue: 2)
        static let updatesFrequently = Traits(rawValue: 4)
        static let header = Traits(rawValue: 8)
    }

    let id: String
    var label: String
    var hint = ""
    var frame: CGRect
    var traits: Traits = []
    var actions: [DuelCastAction] = []
    var activate: (() -> Void)?
}

/// The duel's VoiceOver (decision 8): SpriteKit nodes don't reliably carry custom actions (notably on macOS), so every duel
/// element is an accessibility element over the hosting `SKView`: `UIAccessibilityElement` on iOS and iPadOS (frames in the
/// view's space), `NSAccessibilityElement` on macOS (frames in screen points, through the window).
///
/// The scene's full refresh calls `rebuild(scene:)` (a real change of the model, the layout or the 0.5 s backstop; never
/// a press-only change or a frame), whether or not an assistive technology runs, as SwiftUI kept its elements: Voice
/// Control, Full Keyboard Access and Accessibility Inspector read them too, and iOS can't tell Voice Control runs.
/// Elements are kept by id: an element that stays
/// is updated in place (label, hint, traits, actions, frame) and keeps its identity, so VoiceOver's focus stays on it; only
/// the ones that came or went are made or dropped. A layout change is posted only when the hero, hand or card set really
/// changed (not for INCOMING! coming and going, not for a label), never on the first build, with the focused element when
/// it is still there.
@MainActor
final class DuelAccessibility {
    private(set) weak var view: SKView?
    private(set) var elements: [DuelAXElement] = []
    private var byID: [String: DuelAXElement] = [:]
    /// Every announcement posted (tests), the newest last; the last 20.
    private(set) var announced: [String] = []
    /// Tests: rebuilds run, and layout changes posted.
    private(set) var rebuilds = 0
    private(set) var layoutPosts = 0
    // Announcement state: the watched winner's key (once per key) and each opponent's INCOMING! card (when it appears).
    private var winnerKey: String?
    private var winnerPrimed = false
    private var incoming: [Int: UInt32] = [:]

    init(view: SKView) {
        self.view = view
        #if canImport(UIKit)
        view.isAccessibilityElement = false
        #endif
    }

    /// Brings the elements up to the scene, and posts what changed (the watched winner, INCOMING!).
    func rebuild(scene: DuelScene) {
        announceChanges(scene)
        apply(scene.accessibilityItems(), scene: scene)
    }

    /// Brings the view's elements up to `items` (by id: kept elements are updated in place). Shared by the duel and the
    /// booth's live match (`BoothDuelScene`, Task 11).
    func apply(_ items: [DuelAXItem], scene: SKScene) {
        guard let view else { return }
        rebuilds += 1
        var next: [DuelAXElement] = []
        next.reserveCapacity(items.count)
        for item in items {
            if let e = byID[item.id] {
                e.update(item)
                next.append(e)
            } else {
                next.append(DuelAXElement(item: item, view: view, scene: scene))
            }
        }
        let oldIDs = elements.map(\.item.id), newIDs = next.map(\.item.id)
        byID = Dictionary(next.map { ($0.item.id, $0) }, uniquingKeysWith: { a, _ in a })
        guard oldIDs != newIDs else { return }
        let first = elements.isEmpty
        let kept = Set(oldIDs).intersection(newIDs)
        elements = next
        #if canImport(UIKit)
        view.accessibilityElements = elements
        #else
        view.setAccessibilityChildren(elements)
        for e in elements { e.place() }
        #endif
        // INCOMING! coming and going is no layout change (its own announcement says it); a hero, card or row is.
        func structural(_ ids: [String]) -> Set<String> { Set(ids.filter { !$0.hasPrefix("incoming.") }) }
        guard !first, structural(oldIDs) != structural(newIDs) else { return }
        layoutPosts += 1
        #if canImport(UIKit)
        let focused = UIAccessibility.focusedElement(using: .notificationVoiceOver) as? DuelAXElement
        UIAccessibility.post(notification: .layoutChanged, argument: focused.flatMap { kept.contains($0.item.id) ? $0 : nil })
        #else
        _ = kept
        NSAccessibility.post(element: view, notification: .layoutChanged)
        #endif
    }

    private func announceChanges(_ scene: DuelScene) {
        let m = scene.model
        // The watched match's winner line, once per match and result (`watchWinnerKey`), as the SwiftUI card's onChange.
        let key = m.spectating ? m.watchWinnerKey : nil
        if !winnerPrimed {
            winnerPrimed = true
            winnerKey = key
        } else if key != winnerKey {
            winnerKey = key
            if key != nil, m.watchWinner, let line = m.watchLine { announce(line) }
        }
        // INCOMING!, on every opponent (2v2: each aiming at me), when it appears or its card changes.
        var now: [Int: UInt32] = [:]
        for c in scene.opponentNodes {
            guard let card = c.node.incoming else { continue }
            now[c.slot] = card
            if incoming[c.slot] != card, let rc = m.catalogCards?.card(card) { announce(DuelText.incomingSpoken(rc)) }
        }
        incoming = now
    }

    func announce(_ text: String) {
        announced.append(text)
        if announced.count > 20 { announced.removeFirst(announced.count - 20) }
        #if canImport(UIKit)
        UIAccessibility.post(notification: .announcement, argument: text)
        #else
        let target: Any = view?.window ?? NSApp.mainWindow ?? NSApp as Any
        NSAccessibility.post(element: target, notification: .announcementRequested,
                             userInfo: [.announcement: text, .priority: NSAccessibilityPriorityLevel.high.rawValue])
        #endif
    }
}

#if canImport(UIKit)
/// One duel element on iOS and iPadOS: its frame in the view's space (the scene is y-up, the view y-down).
final class DuelAXElement: UIAccessibilityElement {
    private(set) var item: DuelAXItem
    private weak var scene: SKScene?
    private weak var view: SKView?

    @MainActor
    init(item: DuelAXItem, view: SKView, scene: SKScene) {
        self.item = item
        self.scene = scene
        self.view = view
        super.init(accessibilityContainer: view)
        accessibilityIdentifier = item.id
        accessibilityFrameInContainerSpace = DuelAXElement.viewRect(item.frame, view: view, scene: scene)
        apply(item, actionsChanged: true)
    }

    /// The same element, brought up to `new` (its frame too), so VoiceOver's focus stays on it.
    @MainActor
    func update(_ new: DuelAXItem) {
        let names = item.actions.map(\.name) != new.actions.map(\.name)
        let moved = new.frame != item.frame
        item = new
        if moved, let view, let scene {
            accessibilityFrameInContainerSpace = DuelAXElement.viewRect(new.frame, view: view, scene: scene)
        }
        apply(new, actionsChanged: names)
    }

    @MainActor
    private func apply(_ item: DuelAXItem, actionsChanged: Bool) {
        if accessibilityLabel != item.label { accessibilityLabel = item.label }
        let hint: String? = item.hint.isEmpty ? nil : item.hint
        if accessibilityHint != hint { accessibilityHint = hint }
        var traits: UIAccessibilityTraits = []
        if item.traits.contains(.button) { traits.insert(.button) }
        if item.traits.contains(.selected) { traits.insert(.selected) }
        if item.traits.contains(.updatesFrequently) { traits.insert(.updatesFrequently) }
        if item.traits.contains(.header) { traits.insert(.header) }
        if accessibilityTraits != traits { accessibilityTraits = traits }
        if actionsChanged {
            accessibilityCustomActions = item.actions.indices.map { i in
                UIAccessibilityCustomAction(name: item.actions[i].name) { [weak self] _ in
                    guard let self, self.item.actions.indices.contains(i) else { return false }
                    MainActor.assumeIsolated { self.item.actions[i].run() }
                    return true
                }
            }
        }
    }

    override func accessibilityActivate() -> Bool {
        guard let activate = item.activate else { return false }
        MainActor.assumeIsolated { activate() }
        return true
    }

    /// A scene rect (y up) in the view's points (y down).
    @MainActor
    static func viewRect(_ r: CGRect, view: SKView, scene: SKScene) -> CGRect {
        let a = view.convert(CGPoint(x: r.minX, y: r.minY), from: scene)
        let b = view.convert(CGPoint(x: r.maxX, y: r.maxY), from: scene)
        return CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(b.x - a.x), height: abs(b.y - a.y))
    }
}
#else
/// One duel element on macOS: its frame in screen points, worked out through the window when asked (so it stays right
/// when the window moves), and set with `setAccessibilityFrame` when placed.
final class DuelAXElement: NSAccessibilityElement {
    private(set) var item: DuelAXItem
    private weak var view: SKView?
    private weak var scene: SKScene?

    @MainActor
    init(item: DuelAXItem, view: SKView, scene: SKScene) {
        self.item = item
        self.view = view
        self.scene = scene
        super.init()
        setAccessibilityParent(view)
        setAccessibilityIdentifier(item.id)
        apply(item, actionsChanged: true)
    }

    /// The same element, brought up to `new` (its frame too), so VoiceOver's focus stays on it.
    @MainActor
    func update(_ new: DuelAXItem) {
        let names = item.actions.map(\.name) != new.actions.map(\.name)
        let moved = new.frame != item.frame
        item = new
        if moved { place() }
        apply(new, actionsChanged: names)
    }

    /// Sets the frame in screen points from the view's window.
    @MainActor
    func place() { setAccessibilityFrame(screenFrame()) }

    @MainActor
    private func apply(_ item: DuelAXItem, actionsChanged: Bool) {
        // A header is AXHeading on macOS (SwiftUI's `.isHeader`).
        setAccessibilityRole(item.traits.contains(.button) ? .button
                             : item.traits.contains(.header) ? NSAccessibility.Role(rawValue: "AXHeading") : .staticText)
        if accessibilityLabel() != item.label { setAccessibilityLabel(item.label) }
        let hint: String? = item.hint.isEmpty ? nil : item.hint
        if accessibilityHelp() != hint { setAccessibilityHelp(hint) }
        setAccessibilitySelected(item.traits.contains(.selected))
        if actionsChanged {
            setAccessibilityCustomActions(item.actions.indices.map { i in
                NSAccessibilityCustomAction(name: item.actions[i].name) { [weak self] in
                    guard let self, self.item.actions.indices.contains(i) else { return false }
                    MainActor.assumeIsolated { self.item.actions[i].run() }
                    return true
                }
            })
        }
    }

    override func isAccessibilityElement() -> Bool { true }

    override func accessibilityFrame() -> NSRect { MainActor.assumeIsolated { screenFrame() } }

    override func accessibilityPerformPress() -> Bool {
        guard let activate = item.activate else { return false }
        MainActor.assumeIsolated { activate() }
        return true
    }

    @MainActor
    private func screenFrame() -> NSRect {
        guard let view, let scene, let window = view.window else { return .zero }
        let a = view.convert(CGPoint(x: item.frame.minX, y: item.frame.minY), from: scene)
        let b = view.convert(CGPoint(x: item.frame.maxX, y: item.frame.maxY), from: scene)
        let inView = CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(b.x - a.x), height: abs(b.y - a.y))
        return window.convertToScreen(view.convert(inView, to: nil))
    }
}
#endif

// MARK: The scene's elements

extension DuelScene {
    /// Rebuilds the view's elements from the scene (a full refresh: a change or the 0.5 s backstop; never per frame).
    func accessibilityRefresh() { accessibility?.rebuild(scene: self) }

    /// The duel's elements, top to bottom, with the SwiftUI duel's labels, traits and actions (decision 8).
    func accessibilityItems() -> [DuelAXItem] {
        var items: [DuelAXItem] = []
        let m = model
        let shake = content.position
        func scene(_ node: SKNode, _ r: CGRect) -> CGRect {
            let a = node.convert(CGPoint(x: r.minX, y: r.minY), to: self), b = node.convert(CGPoint(x: r.maxX, y: r.maxY), to: self)
            return CGRect(x: min(a.x, b.x) - shake.x, y: min(a.y, b.y) - shake.y, width: abs(b.x - a.x), height: abs(b.y - a.y))
        }

        // The Message card: its lines, as one element.
        if let message = messageNode {
            items.append(DuelAXItem(id: "message", label: message.lines.joined(separator: ", "),
                                    frame: scene(message, CGRect(x: 0, y: -message.cardHeight, width: message.width, height: message.cardHeight))))
        }
        // The arena's name and the clock.
        if let clock = clockNode {
            let label = [clock.titleText, clock.clockText].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: ", ")
            let f = clock.calculateAccumulatedFrame()
            items.append(DuelAXItem(id: "clock", label: label, frame: scene(clock.parent ?? self, f), traits: .updatesFrequently))
        }

        // The opponent(s): the card's words; INCOMING! on its own. 1v1 (and the look-only mock): a button that casts the
        // picked card. 2v2: "Cast {card} on {name}".
        let teams = teamsNow
        for c in opponentNodes {
            guard let frame = heroFrames[c.slot] else { continue }
            let look = c.node.look
            let words = [look?.name ?? DuelText.opponentFallback,
                         DuelText.opponentClassLine(classID: look?.classID ?? "", shielded: look?.shielded == true, tag: look?.tag),
                         look?.glow.map(DuelText.weakLine) ?? DuelText.noWeakLine(knockedOut: look?.knockedOut == true),
                         DuelText.hpSpoken(look?.hp ?? 0, look?.maxHp ?? 1)]
            var item = DuelAXItem(id: "opponent.\(c.slot)", label: words.joined(separator: ", "), frame: frame)
            if let teams, let hero = teams.hero(c.slot) {
                item.actions = castActions(on: hero, teams)
            } else if !m.spectating {
                item.traits = .button
                item.hint = DuelText.opponentHint(picked: selected != nil)
                item.activate = { [weak self] in
                    guard let self, let id = self.selected, let card = self.model.catalogCards?.card(id) else { return }
                    self.noteCastOrigin(cardID: id)
                    self.model.cast(card)
                    self.selected = nil
                }
            }
            items.append(item)
            if let badge = c.node.badgeFrame, let id = c.node.incoming, let card = m.catalogCards?.card(id) {
                items.append(DuelAXItem(id: "incoming.\(c.slot)", label: DuelText.incomingSpoken(card), frame: scene(c.node, badge)))
            }
        }

        // The hand (a tap picks the card in 1v1, casts it at the default target in 2v2; "Cast" casts it), or the watch row.
        if m.spectating {
            if let row = watchRow {
                let f = CGRect(x: geometry.x0, y: -(geometry.handTop + geometry.handH), width: geometry.column, height: geometry.handH)
                items.append(DuelAXItem(id: "watchRow", label: row, frame: f, traits: .updatesFrequently))
            }
        } else {
            let power = Double(m.me?.powerMilli ?? 0) / 1000
            for (i, node) in handNodes.enumerated() {
                let card = node.card
                let affordable = Double(card.cost) <= power + 0.001
                let r = node.restPosition
                var item = DuelAXItem(id: "hand.\(i)",
                                      label: DuelText.cardSpoken(card, affordable: affordable),
                                      frame: CGRect(x: r.x - node.size.width / 2, y: r.y, width: node.size.width, height: node.size.height))
                if selected == card.wireID { item.traits = .selected }
                item.actions = [DuelCastAction(name: "Cast") { [weak self] in
                    self?.noteCastOrigin(cardID: card.wireID); self?.model.cast(card)
                }]
                item.activate = { [weak self] in
                    guard let self else { return }
                    if self.teamsNow != nil { self.noteCastOrigin(cardID: card.wireID); self.model.cast(card) } else { self.selected = self.selected == card.wireID ? nil : card.wireID }
                }
                items.append(item)
            }
        }

        // The party: "You, {name}, {class}, {hp}"; 2v2: "Cast {card} on {name}".
        let catalog = m.catalogCards
        for node in memberNodes {
            guard let frame = heroFrames[node.slot] else { continue }
            let look = node.look
            let classTitle = PlayerLabel.classTitle(classID: look.classID, catalogName: catalog?.heroClass(look.classID)?.name)
            let name = PlayerLabel.name(name: look.name, classTitle: classTitle)
            let hp = effects.hp[node.slot]
            let label = DuelText.memberSpoken(name: name, classTitle: classTitle, hpText: DuelText.hp(hp?.hp ?? 0, hp?.max ?? 1),
                                              isMe: look.isMe, watched: look.watched)
            var item = DuelAXItem(id: "member.\(node.slot)", label: label, frame: frame)
            if let teams, let hero = teams.hero(node.slot) { item.actions = castActions(on: hero, teams) }
            items.append(item)
        }
        return items
    }

    /// The screen reader's "Cast {card} on {name}" on a hero: one per card in my hand I can pay for and may cast there
    /// (the SwiftUI duel's `castActions(on:_:)`).
    func castActions(on hero: DuelHero, _ teams: DuelTeams) -> [DuelCastAction] {
        let m = model
        guard !m.spectating, m.isLive, let me = m.me else { return [] }
        let power = Double(me.powerMilli) / 1000
        return me.hand.compactMap { id in
            guard let card = m.catalogCards?.card(id), Double(card.cost) <= power + 0.001, m.canTarget(card: id, slot: hero.slot)
            else { return nil }
            let name = teams.castOn.replacingOccurrences(of: "{card}", with: card.name).replacingOccurrences(of: "{name}", with: hero.name)
            let slot = hero.slot
            return DuelCastAction(name: name) { [weak self] in
                self?.noteCastOrigin(cardID: id); self?.model.cast(card, at: slot)
            }
        }
    }
}
