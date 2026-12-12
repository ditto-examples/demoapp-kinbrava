import CoreGraphics
import RRFormat
import RRFx
import Testing

// Task 8: the Swift wrapper over the shared effects module (cpp/fx through the C header rrfx.h, the RRFx target). Every rule
// and number is the module's (its own tests are cpp/fx/tests); these check the bridge: inputs in, drawables, words, tracks
// and pulses out, and the renderer's input gate.
@Suite struct FxEngineTests {
    private func engine() -> FxEngine {
        let fx = FxEngine()
        fx.units(textScale: 1)
        fx.anchors([
            FxAnchor(slot: 0, center: CGPoint(x: 100, y: 100), radius: 30, layer: .party, isMe: true),
            FxAnchor(slot: 1, center: CGPoint(x: 100, y: 400), radius: 50, layer: .stage, isMe: false),
        ])
        return fx
    }

    private func texts(_ fx: FxEngine) -> [String] {
        var out: [String] = []
        fx.frame { d in if d.shape == .text { out.append(d.text) } }
        return out
    }

    private func hit(_ seq: Int64, amount: Int = 12) -> DuelFxInput {
        DuelFxInput(seq: seq, source: .tourneyHit, caster: 0, target: 1, cardID: 203, label: "Fireball", element: "fire", amount: amount)
    }

    @Test func fxEnginePlaysATourneyHit() {
        let fx = engine()
        fx.push(hit(1))
        fx.step(0.3) // the tournament's bolt flies 0.27 s, then the number pops
        #expect(texts(fx).contains("-12"))
        #expect(fx.active)
    }

    /// Final review I1: a knockout no hit reported (the Arena's state edge past `ArenaKoLatch`) is a `.knockOut` input: the
    /// module draws its K.O. over the target. And the pool sizes come from the module (`RRFX_MAX_*`).
    @Test func knockOutInputDrawsTheKoWord() {
        let fx = engine()
        fx.push([DuelFxInput(seq: 1, source: .noPower, caster: 0, target: 0)]) // primes the gate
        fx.push([DuelFxInput(seq: 2, source: .knockOut, caster: 0, target: 1)])
        fx.step(0.05)
        #expect(texts(fx).contains(FxEngine.word(.knockOut)))
        #expect(FxEngine.maxDrawables(.disc) == 60 && FxEngine.maxDrawables(.ring) == 8 && FxEngine.maxDrawables(.text) == 10)
    }

    @Test func fxWordsComeFromTheModule() {
        #expect(FxEngine.word(.blocked) == "BLOCKED!")
        #expect(FxEngine.word(.noPower) == "NO POWER")
        #expect(FxEngine.word(.knockOut) == "K.O.!")
        #expect(FxEngine.word(.weaknessSuffix) == " x3!")
    }

    /// Ruling A: a renderer's first list after a new engine or `reset()` is the backlog of a match under way: it only sets the
    /// floor. Later lists play each newer input once.
    @Test func firstListPrimesWithoutPlaying() {
        let fx = engine()
        fx.push([hit(1), hit(2), hit(3)])
        fx.step(0.3)
        #expect(texts(fx).isEmpty)
        #expect(!fx.active)
        fx.push([hit(1), hit(2), hit(3), hit(4, amount: 7)])
        fx.push([hit(2), hit(3), hit(4, amount: 7)]) // the same list again: nothing new
        fx.step(0.3)
        #expect(texts(fx) == ["-7"])
        fx.reset()
        fx.anchors([FxAnchor(slot: 0, center: CGPoint(x: 100, y: 100), radius: 30, layer: .party, isMe: true),
                    FxAnchor(slot: 1, center: CGPoint(x: 100, y: 400), radius: 50, layer: .stage, isMe: false)])
        fx.push([hit(5, amount: 3)]) // primes again after a reset
        fx.step(0.3)
        #expect(texts(fx).isEmpty)
    }

    @Test func reducedLevelLandsAtOnce() {
        let fx = engine()
        fx.level = .reduced
        #expect(fx.level == .reduced)
        fx.push(hit(1))
        fx.step(0.01)
        #expect(texts(fx).contains("-12"))
    }

    @Test func tracksAndStaticsCrossTheBridge() {
        let fx = engine()
        fx.setHP(slot: 1, hp: 80, max: 100)
        #expect(fx.hp(slot: 1).shown == 80)
        fx.setPower(slot: 0, milli: 3_500, refill: 1, max: 10)
        #expect(fx.power(slot: 0).shown > 0)
        let lift = FxEngine.lift(1)
        #expect(lift.scale > 1)
        #expect(FxEngine.springBack(10) == 0)
        let ring = FxEngine.pulse(.myShield, clock: 0, level: .full, rgb: 0x3366FF, hovered: false, allowed: true)
        #expect(ring.visible)
        #expect(FxEngine.palette(.gold) != 0)
        #expect(FxEngine.elementColor("fire") != FxEngine.elementColor(""))
    }

    // ── Sound (game sound plan 3, Task 4): each admitted input's events go to `soundSink`. ──

    @Test func primedListPlaysNoSound() {
        let fx = engine()
        var heard = 0
        fx.soundSink = { _ in heard += 1 }
        fx.push([hit(1), hit(2), hit(3)])
        #expect(heard == 0)
    }

    @Test func newInputPlaysItsEvents() {
        let fx = engine()
        var heard: [(Int32, Int32)] = []
        fx.soundSink = { e in heard.append((e.kind, e.element)) }
        let primed = [hit(1), hit(2), hit(3)]
        fx.push(primed)
        let next = primed + [hit(4)]
        fx.push(next)
        // A tournament hit is two events (the cast's bolt, then the hit): exactly one fire hit among them.
        let hits = heard.filter { $0.0 == RRFX_KIND_HIT }
        #expect(hits.count == 1)
        #expect(hits.first?.1 == RRFX_ELEMENT_FIRE)
        let once = heard.count
        #expect(once >= 1)
        fx.push(next)
        #expect(heard.count == once)
    }
}
