import RRFormat
import SpriteKit

/// The duel scene's effects state (plan 2026-12-04 Task 10): one `FxEngine` (the shared C++ module), its node pool on the
/// scene's unclipped overlay, the live Reduce Motion reader that sets the engine's level, and what the scene last handed
/// the engine (so a frame hands it nothing new). Owned by `DuelScene.effects`.
@MainActor
final class DuelSceneFx: FxHost {
    /// The match the effects belong to (`DuelModel.fxMatchKey`, the model and watching, and a RESTART's round: `keys`); a
    /// change resets them.
    var matchKey: String?
    var keys = DuelFxMatchKey()
    /// Per slot, the power last set on the engine (the HP is `FxHost.hp`).
    var power: [Int: Int] = [:]
    var handRect: (midX: CGFloat, top: CGFloat)?
    /// The card on its way home after a drag: its hand index, the drag's offset (screen sense), seconds since the release.
    var spring: (index: Int, offset: CGVector, age: TimeInterval)?
    /// The watched result the shimmer last played for (`watchWinnerKey`); `shimmerPrimed` once the first refresh saw it.
    var shimmerKey: String?
    var shimmerPrimed = false
    /// Where I let my last card go (its top centre, engine space) and the engine's clock then: my bolt leaves from there for
    /// `FxEngine.castOriginKeep`, though the card already left the hand (Final review M1; Cocos's `lastCastOrigin`).
    var lastCast: (cardID: UInt32, origin: CGPoint, clock: Double)?
    /// What the frame's pulses need from the model, read in the full refresh (a tournament client builds `me` on each read).
    var myShielded = false
    var oneVOne = false
    /// Tests: how many times the full refresh read `model.fxInputs`.
    private(set) var inputReads = 0
    func countInputRead() { inputReads += 1 }

    /// A new match: every effect, track and the input gate are forgotten (the next list primes again).
    override func reset() {
        super.reset()
        power = [:]; handRect = nil; spring = nil; lastCast = nil
        shimmerKey = nil; shimmerPrimed = false
    }
}

// The scene's side (plan 2026-12-04 Task 10): what the full refresh hands the engine (anchors, the hand, HP and power, the
// new inputs, the result shimmer), and what every frame draws from it (`fxTick`: step, the pool, the shake, the bars and
// gauges, the pulses, the hand's lift, drag, spring-back and NO POWER shake). The frame allocates nothing once warm.
extension DuelScene {
    // MARK: Full refresh

    /// Hands the engine what changed (only on a full refresh: `fxInputs` is rebuilt on each read by a tournament client).
    func fxRefresh(_ members: [Member]) {
        let fx = effects
        let m = model
        let key = fx.keys.key(base: "\(ObjectIdentifier(m).hashValue)|\(m.spectating)|\(m.fxMatchKey ?? "")", live: m.isLive,
                              countingDown: m.countdownUntil != nil)
        if fx.matchKey != key {
            if fx.matchKey != nil { fx.reset() }
            fx.matchKey = key
        }

        fx.setAnchors(fxAnchors())

        let hand: (midX: CGFloat, top: CGFloat)? = handNodes.isEmpty ? nil : (geometry.x0 + geometry.column / 2, -geometry.handTop)
        if hand?.midX != fx.handRect?.midX || hand?.top != fx.handRect?.top {
            fx.handRect = hand
            if let hand { fx.engine.handRect(midX: hand.midX, top: hand.top) } else { fx.engine.clearHandRect() }
        }

        // HP for every hero on screen, power for those whose gauge shows.
        for c in opponentNodes {
            guard let look = c.node.look else { continue }
            fx.setHP(c.slot, look.hp, look.maxHp)
        }
        let catalog = m.catalogCards
        for member in members {
            fx.setHP(member.slot, member.hp, member.maxHp)
            if member.look.isMe, !member.look.watched, let me = m.me {
                let refill = refillingPower() != nil ? Double(catalog?.refillPerSecond ?? 0) : 0
                setPower(member.slot, me.powerMilli, refill: refill, max: catalog?.powerMax ?? 10)
            } else if let p = member.power, member.look.showsPower, !member.look.watched {
                setPower(member.slot, Int((p * 1000).rounded()), refill: 0, max: catalog?.powerMax ?? 10)
            }
        }

        // What the frame's pulses read.
        fx.myShielded = m.me?.shielded == true || teamsNow?.party.contains { $0.isMe && $0.shielded } == true
        fx.oneVOne = teamsNow == nil && !m.spectating

        // The new inputs; an Arena cast of mine leaves from the card I cast.
        let mine = m.mySlot
        fx.countInputRead()
        fx.engine.push(m.fxInputs) { [weak self] input in
            guard let self, input.caster == mine else { return nil }
            if let last = fx.lastCast, last.cardID == input.cardID, fx.engine.clock - last.clock <= FxEngine.castOriginKeep {
                return last.origin
            }
            return self.handCardCenter(input.cardID)
        }

        // The result shimmer once a watched match has its result, over the Message card (full level only, the module's rule).
        let winner = m.spectating && m.watchWinner ? m.watchWinnerKey : nil
        if !fx.shimmerPrimed {
            fx.shimmerPrimed = true
            fx.shimmerKey = winner
        } else if let winner, winner != fx.shimmerKey, let message = messageNode {
            fx.shimmerKey = winner
            fx.engine.result(0, center: CGPoint(x: geometry.x0 + message.width / 2, y: -message.cardHeight / 2), height: message.cardHeight)
        }
    }

    private func setPower(_ slot: Int, _ milli: Int, refill: Double, max: Int) {
        guard effects.power[slot] != milli else { return }
        effects.power[slot] = milli
        effects.engine.setPower(slot: slot, milli: Double(milli), refill: refill, max: max)
    }

    /// Each hero's portrait in scene points (without the shake): the opponents on the stage, the party below.
    private func fxAnchors() -> [FxAnchor] {
        var list: [FxAnchor] = []
        let shake = content.position
        for c in opponentNodes {
            let p = c.node.convert(c.node.portraitCenter, to: self)
            list.append(FxAnchor(slot: c.slot, center: CGPoint(x: p.x - shake.x, y: p.y - shake.y), radius: c.node.portraitRadius,
                                 layer: .stage, isMe: false))
        }
        for node in memberNodes {
            let p = node.convert(node.portraitCenter, to: self)
            list.append(FxAnchor(slot: node.slot, center: CGPoint(x: p.x - shake.x, y: p.y - shake.y), radius: node.portraitRadius,
                                 layer: .party, isMe: node.look.isMe))
        }
        return list
    }

    /// The hand card at `index` is about to be cast (or may be): keep where it stands, moved by `translation` (screen sense)
    /// while dragged, as my bolt's origin (`lastCast`).
    func noteCastOrigin(index: Int, translation: CGVector = .zero) {
        guard handNodes.indices.contains(index) else { return }
        let node = handNodes[index]
        var p = node.restPosition
        p.y += FxEngine.lift(node.isLifted ? 1 : 0).raise + node.size.height / 2
        p.x += translation.dx; p.y -= translation.dy
        let s = (node.parent ?? self).convert(p, to: self)
        effects.lastCast = (node.card.wireID, CGPoint(x: s.x - content.position.x, y: s.y - content.position.y), effects.engine.clock)
    }

    /// `noteCastOrigin` for the hand card `cardID` where it rests (a tap or a screen reader's action).
    func noteCastOrigin(cardID: UInt32) {
        if let i = handNodes.firstIndex(where: { $0.card.wireID == cardID }) { noteCastOrigin(index: i) }
    }

    /// The centre of the hand card `cardID` as it stands now (the Arena cast's bolt leaves from it).
    private func handCardCenter(_ cardID: UInt32) -> CGPoint? {
        guard let node = handNodes.first(where: { $0.card.wireID == cardID }) else { return nil }
        let p = node.convert(CGPoint(x: 0, y: node.size.height / 2), to: self)
        return CGPoint(x: p.x - content.position.x, y: p.y - content.position.y)
    }

    // MARK: Every frame

    /// Steps the engine and draws it: no allocation once warm, and each node set is guarded by its own change check.
    func fxTick(_ dt: TimeInterval) {
        let fx = effects
        fx.stepAndDraw(dt)
        let shake = fx.engine.shake.offset
        let offset = CGPoint(x: shake.dx, y: shake.dy)
        if content.position != offset { content.position = offset }
        fxBars()
        fxPulses()
        if var s = fx.spring {
            s.age += dt
            fx.spring = fx.engine.level == .full && FxEngine.springBack(Float(s.age)) > 0 ? s : nil
        }
        placeHand(dt: dt)
    }

    /// The HP bars (my gold trail) and the power gauges from the engine's tracks.
    private func fxBars() {
        let fx = effects
        for c in opponentNodes {
            guard let max = fx.hp[c.slot]?.max else { continue }
            c.node.bar.set(fraction: CGFloat(fx.engine.hp(slot: c.slot).shown) / CGFloat(Swift.max(1, max)))
        }
        for node in memberNodes {
            if let max = fx.hp[node.slot]?.max, let bar = node.realBar {
                let t = fx.engine.hp(slot: node.slot)
                bar.set(fraction: CGFloat(t.shown) / CGFloat(Swift.max(1, max)))
                if node.look.isMe { bar.set(trail: CGFloat(t.trail) / CGFloat(Swift.max(1, max))) }
            }
            if let gauge = node.gauge, fx.power[node.slot] != nil {
                let p = fx.engine.power(slot: node.slot)
                gauge.set(value: Double(p.shown))
                gauge.set(flash: p.flash, pip: p.pip)
            }
        }
    }

    /// The pulsing rings and outlines (`FxEngine.pulse`): the weakness halo, the shields, the INCOMING! outline, the 1v1
    /// target ring and the drag aura. The drop rings (no pulse) are set with the cards' outlines (`dropRingColor`).
    private func fxPulses() {
        let fx = effects
        let clock = fx.engine.clock, level = fx.engine.level
        let p = press
        let draggedIndex = p?.dragging == true ? p?.cardIndex : nil
        let dragged = draggedIndex.flatMap { handNodes.indices.contains($0) ? handNodes[$0].card : nil }
        let oneVOne = fx.oneVOne
        for c in opponentNodes {
            let node = c.node
            let look = node.look
            node.halo.apply(look?.glow.map { FxEngine.pulse(.weaknessHalo, clock: clock, level: level, rgb: FxEngine.elementColor($0.rawValue),
                                                            hovered: false, allowed: true) }, radius: node.portraitRadius)
            node.shieldRing.apply(look?.shielded == true ? FxEngine.pulse(.opponentShield, clock: clock, level: level, rgb: 0, hovered: false,
                                                                          allowed: true) : nil, radius: node.portraitRadius)
            node.incomingOutline.apply(node.badgeShown ? FxEngine.pulse(.incoming, clock: clock, level: level, rgb: node.incomingRGB,
                                                                        hovered: false, allowed: true) : nil, cornerFromStyle: false)
            // 1v1: while an attack card is dragged (every level), or picked (full level only, as Cocos).
            let aiming = oneVOne && c.index == 0 && (dragged?.isAttack == true || (selected != nil && level == .full))
            node.targetRing.apply(aiming ? FxEngine.pulse(.targetRing, clock: clock, level: level, rgb: 0, hovered: p?.hovered == c.slot,
                                                          allowed: true) : nil)
        }
        let myShield = fx.myShielded
        for node in memberNodes {
            node.shieldRing.apply(node.look.isMe && !node.look.watched && myShield
                                  ? FxEngine.pulse(.myShield, clock: clock, level: level, rgb: 0, hovered: false, allowed: true) : nil,
                                  radius: node.portraitRadius)
        }
        for (i, node) in handNodes.enumerated() {
            node.aura.apply(draggedIndex == i ? FxEngine.pulse(.dragAura, clock: clock, level: level, rgb: 0, hovered: p?.hovered != nil,
                                                               allowed: true) : nil)
        }
    }

    /// Where each hand card stands: home, lifted while picked or dragged (eased over the module's time, `FxLift`; at once
    /// when reduced; `FxEngine.lift` gives the scale and the raise), under the finger while dragged, on its way home after
    /// a release (`FxEngine.springBack`), and shaken by NO POWER (every card but the dragged one).
    func placeHand(dt: TimeInterval) {
        guard !handNodes.isEmpty else { return }
        let fx = effects
        let dragged = press?.dragging == true ? press?.cardIndex : nil
        let fail = fx.engine.cardFailOffset
        let level = fx.engine.level
        for (i, node) in handNodes.enumerated() {
            let lift = FxEngine.lift(node.lift.step(raised: node.isLifted, dt: dt, level: level))
            if node.xScale != lift.scale { node.setScale(lift.scale) }
            var p = node.restPosition
            p.y += lift.raise
            if dragged == i, let t = press?.translation {
                p.x += t.dx; p.y -= t.dy
            } else {
                if let s = fx.spring, s.index == i {
                    let k = FxEngine.springBack(Float(s.age))
                    p.x += s.offset.dx * k; p.y -= s.offset.dy * k
                }
                p.x += fail
            }
            if node.position != p { node.position = p }
        }
    }

    /// A dragged card was let go (cast or not): it springs home from where it was (full level only).
    func springBack(index: Int, translation: CGVector) {
        effects.spring = effects.engine.level == .full ? (index, translation, 0) : nil
    }
}
