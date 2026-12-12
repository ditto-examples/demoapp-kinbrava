import RRFormat
import SpriteKit

/// What a SpriteKit scene that draws the shared hit effects owns (plan 2026-12-04 Tasks 10 and 11): one `FxEngine` (the
/// C++ module), its node pool on the scene's unclipped overlay, the live level reader (`MotionPreference`: GRAPHICS, Low Power Mode, heat, Reduce Motion) that sets the engine's level,
/// the frame clock, and the HP last handed to the engine per slot. The duel (`DuelSceneFx`) and the booth's live match
/// (`BoothDuelFx`) build on it.
@MainActor
class FxHost {
    let engine = FxEngine()
    let pool: FxNodePool
    let motion = MotionPreference()
    /// The last `update(_:)` time (the frame's dt).
    var lastUpdate: TimeInterval?
    /// The anchors last handed to the engine.
    var anchors: [FxAnchor] = []
    /// Per slot, the HP last set on the engine.
    var hp: [Int: (hp: Int, max: Int)] = [:]
    /// The scene's change flag: the level in force changing (GRAPHICS, Low Power Mode, heat, Reduce Motion) refreshes the scene.
    var onLevelChange: (() -> Void)?

    init(layer: SKNode) {
        pool = FxNodePool(layer: layer)
        engine.level = motion.reduced ? .reduced : .full
        // Game sound: each admitted input's effect events (never the priming list) play their cues.
        engine.soundSink = { e in MainActor.assumeIsolated { SoundPlayer.shared.fx(e) } }
        motion.onChange = { [weak self] reduced in
            guard let self else { return }
            engine.level = reduced ? .reduced : .full
            pool.draw(engine) // bolts, bursts and shake clear at once
            onLevelChange?()
        }
    }

    /// A new match (or a restart): every effect, track and the input gate are forgotten (the next list primes again).
    func reset() {
        engine.reset()
        pool.hideAll()
        anchors = []
        hp = [:]
    }

    /// Hands the engine `list` when it differs from the last.
    func setAnchors(_ list: [FxAnchor]) {
        guard list != anchors else { return }
        anchors = list
        engine.anchors(list)
    }

    /// Hands the engine a hero's HP when it changed.
    func setHP(_ slot: Int, _ hp: Int, _ max: Int) {
        if let last = self.hp[slot], last.hp == hp, last.max == max { return }
        self.hp[slot] = (hp, max)
        engine.setHP(slot: slot, hp: Float(hp), max: Float(max))
    }

    /// Steps the engine by the frame's time and draws it on the pool.
    func stepAndDraw(_ dt: TimeInterval) {
        engine.step(dt)
        pool.draw(engine)
    }
}
