import RRFormat
import SpriteKit
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

// The duel's input (plan 2026-12-04 Task 9), the SwiftUI duel's gestures (`ArenaDuelView.cards`, `opponentCard`): touch on
// iOS and iPadOS, the mouse on macOS, both through `beginPress` / `movePress` / `endPress` / `cancelPress` (scene points,
// y up; times in seconds). The thresholds are `DuelDragRule`'s (decision 7): 8 pt starts a drag; in 1v1 a drop on the
// opponent, a drag up past 90 pt or a flick casts; in 2v2 a drop on a hero casts there, and a drag up or a flick onto no
// hero casts where a tap would. A tap picks a card (1v1; tap the opponent to cast it) or casts it at the default target
// (2v2). Watching takes no input.
extension DuelScene {
    /// The release velocity is measured over the last 0.1 s of the drag (decision 7).
    static let velocityWindow: TimeInterval = 0.1

    func beginPress(at point: CGPoint, at time: TimeInterval) {
        cancelPress()
        guard !model.spectating else { return }
        // The card's own box where it rests (lifted while picked), not where it is drawn: a card still springing home, or its
        // glow, doesn't move what a press lands on.
        let local = handLayer(point)
        let index = handNodes.firstIndex { node in
            let r = node.restPosition, raise = FxEngine.lift(node.isLifted ? 1 : 0).raise
            return CGRect(x: r.x - node.size.width / 2, y: r.y + raise, width: node.size.width, height: node.size.height).contains(local)
        }
        let opponent = index == nil && teamsNow == nil ? heroSlot(at: point).flatMap { slot in
            slot != model.mySlot && !memberSlots.contains(slot) ? slot : nil
        } : nil
        guard index != nil || opponent != nil else { return }
        press = Press(start: point, startTime: time, cardIndex: index, cardID: index.map { handNodes[$0].card.wireID },
                      opponentSlot: opponent, samples: [(time, point)])
        if index != nil { SoundPlayer.shared.cue("ui.card.pickup") }
    }

    func movePress(to point: CGPoint, at time: TimeInterval) {
        guard var p = press else { return }
        // Screen sense: y grows down.
        let t = CGVector(dx: point.x - p.start.x, dy: -(point.y - p.start.y))
        if DuelDragRule.started(t) { p.moved = true }
        // A press on the opponent only remembers that it moved (it is then no tap, as SwiftUI's tap failed).
        guard let i = p.cardIndex, handNodes.indices.contains(i) else { press = p; return }
        p.samples.append((time, point))
        if p.samples.count > 32 { p.samples.removeFirst(p.samples.count - 32) }
        if !p.dragging, DuelDragRule.started(t) {
            p.dragging = true
            SoundPlayer.shared.cue("ui.card.drag")
        }
        p.translation = t
        if p.dragging {
            let id = handNodes[i].card.wireID
            if teamsNow == nil {
                // The target ring brightens while the card is over the opponent (Task 10).
                let over = heroSlot(at: point)
                p.hovered = over == model.opponentSlot ? over : nil
                model.aim(card: id, progress: DuelDragRule.aimProgress(oneVOne: true, translation: t, overHero: false))
            } else {
                // 2v2: the aim follows the hero under the finger.
                let over = heroSlot(at: point)
                p.hovered = over
                model.aim(card: id, at: over, progress: DuelDragRule.aimProgress(oneVOne: false, translation: t, overHero: over != nil))
            }
        }
        press = p
    }

    func endPress(at point: CGPoint, at time: TimeInterval) {
        guard let p = press else { return }
        press = nil
        let m = model
        if let i = p.cardIndex, handNodes.indices.contains(i) {
            let card = handNodes[i].card
            // Where the card is let go: my bolt leaves from there, though a cast takes it out of the hand at once.
            noteCastOrigin(index: i, translation: p.dragging ? p.translation : .zero, dragged: p.dragging)
            if !p.dragging {
                // A tap: 2v2 casts where `defaultTarget` says; 1v1 picks the card (again: puts it down).
                // Only a cast drops the card's drag mark; picking a card leaves it (its dragged cast may still be on its way).
                if teamsNow != nil {
                    effects.markDrag(card.wireID, dragged: false, clock: effects.engine.clock)
                    m.cast(card); SoundPlayer.shared.cue("ui.card.cast")
                } else {
                    selected = selected == card.wireID ? nil : card.wireID
                }
            } else {
                let t = CGVector(dx: point.x - p.start.x, dy: -(point.y - p.start.y))
                let flung = DuelDragRule.flung(translation: t, velocity: velocity(p.samples + [(time, point)]))
                var cast = false
                if teamsNow != nil {
                    // Dropped on a hero: cast there (one it may not land on says "not now"); else dragged up or flicked
                    // onto no hero: where a tap would go.
                    // (`cast`: only what the client sends, so a "not now" leaves no drag mark.)
                    if let slot = heroSlot(at: point) {
                        cast = m.canTarget(card: card.wireID, slot: slot)
                        m.cast(card, at: slot)
                    } else if flung { m.cast(card); cast = true }
                } else if heroSlot(at: point) == m.opponentSlot || flung {
                    m.cast(card)
                    cast = true
                }
                // A card let go on its target by a drag doesn't fly: its mark lasts until its input (a spring-back leaves none).
                if cast { effects.markDrag(card.wireID, dragged: true, clock: effects.engine.clock) }
                SoundPlayer.shared.cue(cast ? "ui.card.cast" : "ui.card.return")
                m.endAim()
                springBack(index: i, translation: p.translation)
            }
        } else if let slot = p.opponentSlot, !p.moved,
                  !DuelDragRule.started(CGVector(dx: point.x - p.start.x, dy: point.y - p.start.y)), heroSlot(at: point) == slot {
            // A tap on the opponent (under 8 pt of movement, released on it) casts the picked card.
            if let id = selected, let card = m.catalogCards?.card(id) {
                noteCastOrigin(cardID: id)
                m.cast(card); selected = nil
                SoundPlayer.shared.cue("ui.card.cast")
            }
        }
        refresh()
    }

    /// Ends a press with no cast (a layout change mid-drag, a cancelled touch); a drag's aim ends.
    func cancelPress() {
        guard let p = press else { return }
        press = nil
        if p.dragging {
            model.endAim()
            SoundPlayer.shared.cue("ui.card.return")
            if let i = p.cardIndex { springBack(index: i, translation: p.translation) }
        }
    }

    /// The velocity (screen sense, pt/s) over the last `velocityWindow` of `samples`.
    private func velocity(_ samples: [(time: TimeInterval, point: CGPoint)]) -> CGVector {
        guard let last = samples.last else { return .zero }
        let first = samples.first { last.time - $0.time <= Self.velocityWindow } ?? last
        let dt = last.time - first.time
        guard dt > 0 else { return .zero }
        return CGVector(dx: (last.point.x - first.point.x) / dt, dy: -(last.point.y - first.point.y) / dt)
    }

    private func handLayer(_ point: CGPoint) -> CGPoint { convert(point, to: handNodes.first?.parent ?? self) }

    private var memberSlots: Set<Int> { Set(partyMembers().map(\.slot)) }

    // MARK: Touch and mouse

    #if canImport(UIKit)
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard press == nil, let t = touches.first else { return }
        tracked = t
        beginPress(at: t.location(in: self), at: t.timestamp)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = tracked, touches.contains(t) else { return }
        movePress(to: t.location(in: self), at: t.timestamp)
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = tracked, touches.contains(t) else { return }
        tracked = nil
        endPress(at: t.location(in: self), at: t.timestamp)
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let t = tracked, touches.contains(t) else { return }
        tracked = nil
        cancelPress()
    }
    #else
    override func mouseDown(with event: NSEvent) { beginPress(at: event.location(in: self), at: event.timestamp) }
    override func mouseDragged(with event: NSEvent) { movePress(to: event.location(in: self), at: event.timestamp) }
    override func mouseUp(with event: NSEvent) { endPress(at: event.location(in: self), at: event.timestamp) }
    #endif
}
