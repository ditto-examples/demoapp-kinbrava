import RRFormat
import SpriteKit

/// The booth's effects (plan 2026-12-04 Task 11, decision 9): the shared `FxHost` (engine, pool, Reduce Motion, HP), plus
/// the match it follows. Owned by `BoothDuelScene.effects`. The booth draws no power gauge, so it hands the engine no power.
@MainActor
final class BoothDuelFx: FxHost {
    /// The match the effects belong to; a new match id resets them.
    private(set) var matchID: String?
    /// The cards moved or were rebuilt: send the anchors again.
    var anchorsChanged = true
    /// The frame rate the last frame asked for (60 while an effect moves, 30 otherwise).
    var fps = 0

    /// The match shown is `id`: a new one forgets every effect, track and the gate.
    func follow(match id: String) {
        guard id != matchID else { return }
        if matchID != nil { reset() }
        matchID = id
    }

    override func reset() {
        super.reset()
        anchorsChanged = true
    }

    /// The host's hits (newest last): the module's gate decides what plays (the first list after a reset only primes);
    /// a list whose newest seq is not above the gate's floor is not even mapped.
    func push(_ hits: [TourneyWatchHit], catalog: RaidCatalog?) {
        let newest = Int64(hits.last?.seq ?? 0)
        if engine.gatePrimed, newest <= engine.gateLast { return }
        engine.push(hits.map { DuelFxInput.from($0, name: { catalog?.card($0)?.name }, element: { catalog?.card($0)?.element?.rawValue }) })
    }
}

// The scene's side: what a full refresh hands the engine (the match, the anchors, HP, the new hits), and what every frame
// draws from it (step, the pool, the shake on the hit card, the HP bars). The frame allocates nothing once warm.
extension BoothDuelScene {
    func fxRefresh() {
        let fx = effects
        fx.follow(match: input.feed.matchID)
        // A restart: the heroes are gone for its countdown, so the bars start again from the new State (no slide up
        // from the old HP); the match's hits were cleared with them, so the next list primes.
        if !fx.hp.isEmpty, input.feed.heroes.isEmpty { fx.reset() }
        for card in fighters where card.hero == nil { fx.hp[card.seat.slot] = nil }
        if fx.anchorsChanged {
            fx.anchorsChanged = false
            fx.setAnchors(fighters.map { card in
                FxAnchor(slot: card.seat.slot, center: CGPoint(x: card.basePosition.x + card.portraitCenter.x,
                                                               y: card.basePosition.y + card.portraitCenter.y),
                         radius: card.portraitRadius, layer: .overlay, isMe: false)
            })
        }
        for card in fighters {
            guard let h = card.hero else { continue }
            fx.setHP(card.seat.slot, h.hp, h.maxHp)
        }
        fx.push(input.fxHits(), catalog: input.catalog)
    }

    /// Steps the engine and draws it; the shake moves only the card that was hit; the bars follow the HP tracks.
    func fxTick(_ dt: TimeInterval) {
        let fx = effects
        fx.stepAndDraw(dt)
        let shake = fx.engine.shake
        for card in fighters {
            var p = card.basePosition
            if card.seat.slot == shake.slot { p.x += shake.offset.dx; p.y += shake.offset.dy }
            if card.position != p { card.position = p }
            guard card.hero != nil, let max = fx.hp[card.seat.slot]?.max else { continue }
            card.set(shownHP: CGFloat(fx.engine.hp(slot: card.seat.slot).shown) / CGFloat(Swift.max(1, max)))
        }
        // The iPad also hosts the match: draw at 30 fps while nothing moves.
        let want = fx.engine.active ? 60 : 30
        if want != fx.fps, let view {
            fx.fps = want
            view.preferredFramesPerSecond = want
        }
    }
}
