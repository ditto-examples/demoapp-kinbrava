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
    /// Where I let my last card go (its centre, engine space), its size, whether a drag let it go there, and the engine's
    /// clock then: my bolt leaves from there for `FxEngine.castOriginKeep`, though the card already left the hand (Final
    /// review M1; Cocos's `lastCastOrigin`); a card I tapped flies from there.
    var lastCast: (cardID: UInt32, origin: CGPoint, size: CGSize, dragged: Bool, clock: Double)?
    /// The drag marks: per card I let go from a drag, the engine's clock then. A card let go from a drag is already at its
    /// target: my first admitted input for it uses the mark up and doesn't fly, however late it comes back (a tournament hit
    /// waits for the host), up to `FxEngine.castDragMarkKeep`. A tap of the card drops its mark.
    var dragMarks: [(cardID: UInt32, clock: Double)] = []
    /// Per card and caster, the engine's clock of the last admitted input of mine (flown or not): the same cast within
    /// `FxEngine.cardFlightRepeat` doesn't fly again (an "all" card's hits may straddle a frame).
    var sameCasts: [(cardID: UInt32, caster: Int, clock: Double)] = []
    /// The card flights (`FxEngine.cardFlight`): a card of mine cast without a drag flies from its hand spot to its target,
    /// over the effects. A fixed pool of `FxEngine.maxCardFlights` nodes, made once (a third flight takes the oldest's);
    /// each keeps the card faces it built, one per card id.
    let flights: [CardFlightNode]
    /// The hand the last rebuild replaced (each card's centre in engine space and size) and the engine's clock then: a cast
    /// whose input comes after its card left the hand (an auto-play cast) flies from there, within `castOriginKeep`.
    var retiredHand: [(cardID: UInt32, center: CGPoint, size: CGSize)] = []
    var retiredAt: Double = 0
    /// What the frame's pulses need from the model, read in the full refresh (a tournament client builds `me` on each read).
    var myShielded = false
    var oneVOne = false
    /// Tests: how many times the full refresh read `model.fxInputs`.
    private(set) var inputReads = 0
    func countInputRead() { inputReads += 1 }

    override init(layer: SKNode) {
        flights = (0..<FxEngine.maxCardFlights).map { _ in CardFlightNode() }
        super.init(layer: layer)
        for f in flights {
            f.zPosition = 3 // over the bolts, bursts and pops: the card turns into the spell
            layer.addOrdered(f)
        }
    }

    /// A new match: every effect, track and the input gate are forgotten (the next list primes again).
    override func reset() {
        super.reset()
        power = [:]; handRect = nil; spring = nil; lastCast = nil
        dragMarks = []; sameCasts = []
        shimmerKey = nil; shimmerPrimed = false
        stopFlights()
        retiredHand = []
    }

    func stopFlights() { for f in flights { f.stop() } }

    /// Sets (a drag let `cardID` go) or drops (a tap) the card's drag mark at `clock`.
    func markDrag(_ cardID: UInt32, dragged: Bool, clock: Double) {
        dragMarks.removeAll { $0.cardID == cardID }
        if dragged { dragMarks.append((cardID, clock)) }
    }

    /// My admitted input of `cardID` by `caster` at `clock`: uses the card's drag mark up and notes the cast; returns how
    /// long ago (ms) the mark was set and the same cast was last seen, nil for none (`FxEngine.cardFlies`).
    func takeCast(_ cardID: UInt32, caster: Int, clock: Double) -> (markMs: Double?, sinceMs: Double?) {
        var mark: Double?
        if let i = dragMarks.firstIndex(where: { $0.cardID == cardID }) {
            mark = (clock - dragMarks[i].clock) * 1000
            dragMarks.remove(at: i)
        }
        var since: Double?
        if let i = sameCasts.firstIndex(where: { $0.cardID == cardID && $0.caster == caster }) {
            since = (clock - sameCasts[i].clock) * 1000
            sameCasts[i].clock = clock
        } else {
            sameCasts.append((cardID, caster, clock))
        }
        return (mark, since)
    }

    /// Tests: the flights in the air.
    var flying: Int { flights.filter(\.flying).count }
}

/// One pooled card flight: a copy of the cast card's face (a `HandCardNode`, built the first time this node flies that card
/// at that size and kept, hidden, for the next time; a new size or text scale builds them again), moved, scaled and faded
/// each frame from the module's `FxEngine.cardFlight`. Its origin is the card's centre. Decorative: not a VoiceOver element
/// (the scene's elements are `DuelAccessibility`'s).
@MainActor
final class CardFlightNode: SKNode {
    private(set) var face: HandCardNode?
    private var faces: [UInt32: HandCardNode] = [:]
    private var faceSize = CGSize.zero
    private var faceScale: CGFloat = 0
    private(set) var cardID: UInt32 = 0
    private(set) var startClock: Double = 0
    private(set) var start = CGPoint.zero, end = CGPoint.zero

    override init() {
        super.init()
        isHidden = true
        isUserInteractionEnabled = false
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    var flying: Bool { !isHidden }

    /// Starts a flight of `card` (`size`, drawn at the fight's `textScale`) from `from` to `to` (engine space) at `clock`.
    func launch(card: RaidCard, size: CGSize, textScale: CGFloat, from: CGPoint, to: CGPoint, clock: Double) {
        if faceSize != size || faceScale != textScale {
            for f in faces.values { f.removeFromParent() }
            faces.removeAll()
            face = nil
            faceSize = size
            faceScale = textScale
        }
        let next: HandCardNode
        if let f = faces[card.wireID] {
            next = f
        } else {
            next = HandCardNode(card: card, size: size, scale: textScale)
            next.position = CGPoint(x: 0, y: -size.height / 2) // a hand card's position is its bottom centre
            addOrdered(next)
            faces[card.wireID] = next
        }
        if face !== next { face?.isHidden = true }
        next.isHidden = false
        face = next
        cardID = card.wireID
        start = from; end = to; startClock = clock
        position = from
        setScale(1)
        alpha = 1
        isHidden = false
    }

    /// Where the flight is at the engine's `clock` (hidden once it is over, and at once when reduced). Allocates nothing.
    func step(clock: Double, level: FxLevel) {
        guard !isHidden else { return }
        let f = FxEngine.cardFlight(from: start, to: end, ageMs: (clock - startClock) * 1000, level: level)
        if f.done { isHidden = true; return }
        if position != f.center { position = f.center }
        if xScale != f.scale || yScale != f.scale { setScale(f.scale) }
        if alpha != f.alpha { alpha = f.alpha }
    }

    func stop() { if !isHidden { isHidden = true } }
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
        fx.engine.push(m.fxInputs, origin: { [weak self] input in
            guard let self, input.caster == mine else { return nil }
            if let last = fx.lastCast, last.cardID == input.cardID, fx.engine.clock - last.clock <= FxEngine.castOriginKeep {
                return last.origin
            }
            return self.handCardCenter(input.cardID)
        }, admitted: { [weak self] input in self?.startCardFlight(input, mine: m.spectating ? nil : mine) })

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
    /// while `dragged`, as my bolt's origin (`lastCast`). It leaves the drag marks alone: the caller sets one only for a
    /// drag that casts (`markDrag`), and a cast by tap drops it (`noteCastOrigin(cardID:)`); a tap that only picks a card
    /// touches neither.
    func noteCastOrigin(index: Int, translation: CGVector = .zero, dragged: Bool = false) {
        guard handNodes.indices.contains(index) else { return }
        let node = handNodes[index]
        var p = node.restPosition
        p.y += FxEngine.lift(node.isLifted ? 1 : 0).raise + node.size.height / 2
        p.x += translation.dx; p.y -= translation.dy
        let s = (node.parent ?? self).convert(p, to: self)
        effects.lastCast = (node.card.wireID, CGPoint(x: s.x - content.position.x, y: s.y - content.position.y), node.size, dragged,
                            effects.engine.clock)
    }

    /// The hand is about to be rebuilt (a hand change, or the whole scene: call it before the nodes are removed): keep where
    /// each card that leaves stood (a cast whose input comes after its card left flies from there), only when a card left
    /// (a relayout or a draw keeps the last list), and a whole new hand (no card in common: a new match) stops the flights.
    func retireHand(_ nodes: [HandCardNode], next: [UInt32]) {
        guard !nodes.isEmpty else { return }
        let fx = effects
        if !nodes.contains(where: { next.contains($0.card.wireID) }) { fx.stopFlights() }
        guard nodes.contains(where: { !next.contains($0.card.wireID) }) else { return }
        fx.retiredHand.removeAll(keepingCapacity: true)
        for node in nodes where !next.contains(node.card.wireID) {
            let p = node.convert(CGPoint(x: 0, y: node.size.height / 2), to: self)
            fx.retiredHand.append((node.card.wireID, CGPoint(x: p.x - content.position.x, y: p.y - content.position.y), node.size))
        }
        fx.retiredAt = fx.engine.clock
    }

    /// My card's input was admitted: it flies to its target unless a drag let it go there or it is the same cast again (the
    /// module's `cardFlies`, with the card's drag mark, used up here, and the last time this cast was seen), from where I let
    /// it go (a tap, a press on the opponent, a screen reader's action), else from where it stands in the hand, else from
    /// where it stood in the hand just replaced (an auto-play cast). `mine` is nil while watching.
    private func startCardFlight(_ input: DuelFxInput, mine: Int?) {
        let fx = effects
        let clock = fx.engine.clock
        // Only a cast of my card counts (and uses its mark up); a reduced level flies nothing.
        guard FxEngine.cardFlies(input, mySlot: mine, level: fx.engine.level) else { return }
        let seen = fx.takeCast(input.cardID, caster: input.caster, clock: clock)
        guard FxEngine.cardFlies(input, mySlot: mine, dragMarkAgeMs: seen.markMs, sinceSameCastMs: seen.sinceMs,
                                 level: fx.engine.level) else { return }
        var kept = fx.lastCast
        if let k = kept, k.dragged || k.cardID != input.cardID || clock - k.clock > FxEngine.castOriginKeep { kept = nil }
        guard let end = fx.anchors.first(where: { $0.slot == input.target })?.center,
              let card = model.catalogCards?.card(input.cardID) else { return }
        let home: (center: CGPoint, size: CGSize)
        if let k = kept {
            home = (k.origin, k.size)
        } else if let node = handNodes.first(where: { $0.card.wireID == input.cardID }), let c = handCardCenter(input.cardID) {
            home = (c, node.size)
        } else if clock - fx.retiredAt <= FxEngine.castOriginKeep, let r = fx.retiredHand.first(where: { $0.cardID == input.cardID }) {
            home = (r.center, r.size)
        } else {
            return
        }
        guard let slot = fx.flights.first(where: { !$0.flying }) ?? fx.flights.min(by: { $0.startClock < $1.startClock }) else { return }
        slot.launch(card: card, size: home.size, textScale: fightTextScale, from: home.center, to: end, clock: clock)
    }

    /// `noteCastOrigin` for the hand card `cardID` where it rests, as it is cast by a tap or a screen reader's action: the
    /// card's drag mark goes (this cast was no drag).
    func noteCastOrigin(cardID: UInt32) {
        if let i = handNodes.firstIndex(where: { $0.card.wireID == cardID }) { noteCastOrigin(index: i) }
        effects.markDrag(cardID, dragged: false, clock: effects.engine.clock)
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
        let clock = fx.engine.clock, level = fx.engine.level
        for f in fx.flights { f.step(clock: clock, level: level) }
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
