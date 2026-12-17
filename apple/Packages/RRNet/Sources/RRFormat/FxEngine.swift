import CoreGraphics
import Foundation
import RRFx

// The duel's hit effects on Apple (Task 8): a thin Swift face on the shared C++17 module `cpp/fx` (the RRFx target), through
// its C header `rrfx.h` only. Every rule, number, colour and effect word lives in the module, the same one the Cocos player
// draws with; nothing here decides what an effect looks like. Sizes are points (Apple passes density 1), y-up like SpriteKit.
// An engine is not thread-safe: use it from one thread (the scene's update loop).

/// The effects level: `.reduced` is the system's Reduce Motion (no bolts, bursts or shake; numbers and words still pop).
public enum FxLevel: Sendable, Equatable { case full, reduced }

/// Which of the scene's three layers a drawable or an anchor belongs to (a hint: the module's bolts, bursts and pops are
/// drawn unclipped, as Cocos draws them).
public enum FxLayer: Sendable, Equatable { case stage, party, overlay }

/// A drawable's shape: a filled disc, a ring (`segments` 6 = the hex ring) or a text pop.
public enum FxShape: Sendable, Equatable { case disc, ring, text }

/// The pulsing rings and outlines (`rrfx::PulseKind`).
public enum FxPulse: Sendable, Equatable { case weaknessHalo, opponentShield, myShield, incoming, dropRing, targetRing, dragAura }

/// The effect words; they live only in the module.
public enum FxWord: Sendable, Equatable { case blocked, shield, noPower, knockOut, reflect, weaknessSuffix }

/// The colours a renderer draws its bars and gauges with (`RRFX_PALETTE_*`).
public enum FxPalette: Sendable, Equatable { case gold, hurt, heal, block, warn, dropWarn, hpRed, trackDark, gleam, white, draw, elementNone, popShadow }

/// A hero's place on screen, by slot.
public struct FxAnchor: Sendable, Equatable {
    public var slot: Int
    public var center: CGPoint
    public var radius: CGFloat
    public var layer: FxLayer
    public var isMe: Bool
    public init(slot: Int, center: CGPoint, radius: CGFloat, layer: FxLayer, isMe: Bool) {
        self.slot = slot; self.center = center; self.radius = radius; self.layer = layer; self.isMe = isMe
    }
}

/// One thing to draw this frame. `alpha` is 0…255; `rgb` 0xRRGGBB; `text` is "" for discs and rings.
public struct FxDrawable: Sendable, Equatable {
    public var shape: FxShape
    public var layer: FxLayer
    public var center: CGPoint
    public var radius: CGFloat
    public var thickness: CGFloat
    public var segments: Int
    public var rgb: UInt32
    public var alpha: CGFloat
    public var scale: CGFloat
    public var text: String
    public var textSize: CGFloat
    public init(shape: FxShape, layer: FxLayer, center: CGPoint, radius: CGFloat, thickness: CGFloat, segments: Int, rgb: UInt32,
                alpha: CGFloat, scale: CGFloat, text: String, textSize: CGFloat) {
        self.shape = shape; self.layer = layer; self.center = center; self.radius = radius; self.thickness = thickness
        self.segments = segments; self.rgb = rgb; self.alpha = alpha; self.scale = scale; self.text = text; self.textSize = textSize
    }
}

/// How a pulsing ring or outline looks now (`rrfx_ring_style`); sizes in points.
public struct FxRing: Sendable, Equatable {
    public var alpha: CGFloat
    public var pad: CGFloat
    public var thickness: CGFloat
    public var radius: CGFloat
    public var rgb: UInt32
    public var visible: Bool
    public init(alpha: CGFloat, pad: CGFloat, thickness: CGFloat, radius: CGFloat, rgb: UInt32, visible: Bool) {
        self.alpha = alpha; self.pad = pad; self.thickness = thickness; self.radius = radius; self.rgb = rgb; self.visible = visible
    }
}

/// Owns one `rrfx_engine` (freed in `deinit`). Feed it the duel model's `fxInputs` with `push(_:origin:)` (the renderer's
/// input gate: the first list after `init` or `reset()` only sets the floor, so a scene built mid-match or a phone that
/// watches late plays nothing stale; later lists play each newer input once), `step` it every frame, and draw `frame`.
public final class FxEngine {
    private let engine: OpaquePointer

    /// Game sound: called once per effect event of each input the list push admits (`rrfx_map` on that input); never for
    /// the priming list or a seq already pushed. The player turns each event into its cue (`SoundPlayer.fx`).
    public var soundSink: ((rrfx_event) -> Void)?
    /// rrfx_map's out buffer, held by the engine: no allocation per hit.
    private var soundEvents = [rrfx_event](repeating: rrfx_event(), count: 4)

    public init() {
        guard let e = rrfx_engine_new() else { fatalError("rrfx_engine_new: out of memory") }
        engine = e
    }

    deinit { rrfx_engine_free(engine) }

    // MARK: Setup

    /// Points × `density` (Apple: 1); text sizes also × `textScale` (the fight text scale, capped by the caller).
    public func units(density: Float = 1, textScale: Float) { rrfx_set_units(engine, density, textScale) }

    /// Switching to `.reduced` clears bolts, bursts and shake at once and snaps the bars.
    public var level: FxLevel = .full {
        didSet { if level != oldValue { rrfx_set_level(engine, level == .reduced ? RRFX_LEVEL_REDUCED : RRFX_LEVEL_FULL) } }
    }

    public func anchors(_ list: [FxAnchor]) {
        let c = list.map { a in
            rrfx_anchor(slot: Int32(clamping: a.slot), x: Float(a.center.x), y: Float(a.center.y), radius: Float(a.radius),
                        layer: Self.layer(a.layer), is_me: a.isMe)
        }
        c.withUnsafeBufferPointer { rrfx_set_anchors(engine, $0.baseAddress, Int32(clamping: $0.count)) }
    }

    /// Where NO POWER shows: over the hand.
    public func handRect(midX: CGFloat, top: CGFloat) { rrfx_set_hand_rect(engine, Float(midX), Float(top)) }

    /// No hand on screen (watching): NO POWER shows over my anchor.
    public func clearHandRect() { rrfx_clear_hand_rect(engine) }

    /// The card a bolt of `slot` leaves from; with `seq` (> 0) it belongs to that cast only.
    public func castOrigin(slot: Int, point: CGPoint, seq: Int64 = 0) {
        rrfx_set_cast_origin_for(engine, Int32(clamping: slot), seq, Float(point.x), Float(point.y))
    }

    /// A new match: forgets every effect, the tracks and the input gate (the next list primes again).
    public func reset() { rrfx_reset(engine) }

    // MARK: Feeding

    /// One input, straight to the module (it drops a seq it has already seen). Bypasses the input gate.
    public func push(_ input: DuelFxInput) { push(input, sound: false) }

    private func push(_ input: DuelFxInput, sound: Bool) {
        input.label.withCString { label in
            var c = rrfx_input_defaults()
            c.seq = input.seq
            c.source = Self.source(input.source)
            c.caster = Int32(clamping: input.caster)
            c.target = Int32(clamping: input.target)
            c.aimed = Int32(clamping: input.aimed)
            c.label = label
            c.element = Self.element(input.element)
            c.amount = Int32(clamping: input.amount)
            c.weakness = input.weakness
            c.blocked = input.blocked
            c.knocked_out = input.knockedOut
            c.poison = input.poison
            c.siphon = input.siphon
            c.reflected = Int32(clamping: input.reflected)
            c.self_effect = Self.selfEffect(input.selfEffect)
            c.healed = Int32(clamping: input.healed)
            c.power = Int32(clamping: input.power)
            c.revived = input.revived
            c.shielded = input.shielded
            c.guarded = input.guarded
            rrfx_push(engine, &c)
            if sound, let sink = soundSink {
                let n = soundEvents.withUnsafeMutableBufferPointer { rrfx_map(&c, $0.baseAddress, Int32($0.count)) }
                for i in 0..<min(Int(n), soundEvents.count) { sink(soundEvents[i]) }
            }
        }
    }

    /// The duel model's whole list (newest last), as it is sent again and again: the first list since `init` or `reset()`
    /// only sets the floor (ruling A); later, each input with a seq above the last one pushed, once. `origin` gives an
    /// Arena cast's starting point (the card I cast, the opponent's portrait); nil leaves the module's default. `admitted`
    /// sees each input the gate lets through, once, after it was pushed (a renderer starts its card flight there).
    public func push(_ list: [DuelFxInput], origin: (DuelFxInput) -> CGPoint? = { _ in nil },
                     admitted: (DuelFxInput) -> Void = { _ in }) {
        let newest = list.map(\.seq).max() ?? 0
        if rrfx_gate_prime(engine, newest) { return }
        for input in list where rrfx_gate_admit(engine, input.seq) {
            if input.source == .arenaCast, input.caster != input.target, level == .full, let point = origin(input) {
                castOrigin(slot: input.caster, point: point, seq: input.seq)
            }
            push(input, sound: true)
            admitted(input)
        }
    }

    /// The input gate's floor (the newest seq primed or admitted; 0 after `reset()`), and whether a list primed it since:
    /// a renderer skips building a list whose newest seq is not above it.
    public var gateLast: Int64 { rrfx_gate_last(engine) }
    public var gatePrimed: Bool { rrfx_gate_primed(engine) }

    /// The match's end: 1 win, -1 lose, 0 other, over a card centred at `center` of that height.
    public func result(_ outcome: Int, center: CGPoint, height: CGFloat) {
        rrfx_push_result(engine, Int32(clamping: outcome), Float(center.x), Float(center.y), Float(height))
    }

    // MARK: Stepping

    /// The module clamps one step to 0.05 s; a longer frame is stepped in pieces of at most that, up to `maxStep` in all
    /// (after a longer pause the effects simply end), so effects keep real time on a hitch.
    public func step(_ dt: TimeInterval) {
        var left = min(max(dt, 0), Self.maxStep)
        while left > 0 {
            let piece = min(left, Self.stepPiece)
            rrfx_step(engine, Float(piece))
            left -= piece
        }
    }

    static let stepPiece: TimeInterval = 0.05
    static let maxStep: TimeInterval = 1

    /// Anything still animating (bolts, bursts, pops, shake, bars). The power gauge's refill is not counted.
    public var active: Bool { rrfx_active(engine) }

    /// The engine's clock, for `pulse`.
    public var clock: Double { rrfx_clock(engine) }

    // MARK: Reading

    /// Builds the frame and visits each drawable in order. Discs and rings carry "" as text, so only a text pop makes a
    /// string (a short one fits Swift's inline string storage).
    public func frame(_ body: (FxDrawable) -> Void) {
        let n = rrfx_frame(engine)
        var d = rrfx_drawable()
        var i: Int32 = 0
        while i < n {
            if rrfx_drawable_at(engine, i, &d) {
                let shape = Self.shape(d.shape)
                body(FxDrawable(shape: shape, layer: Self.layer(d.layer), center: CGPoint(x: CGFloat(d.x), y: CGFloat(d.y)),
                                radius: CGFloat(d.radius), thickness: CGFloat(d.thickness), segments: Int(d.segments), rgb: d.rgb,
                                alpha: CGFloat(d.alpha), scale: CGFloat(d.scale),
                                text: shape == .text && d.text != nil ? String(cString: d.text) : "", textSize: CGFloat(d.text_size)))
            }
            i += 1
        }
    }

    /// The last frame's shake offset and the slot whose hit started it (-1 = none).
    public var shake: (offset: CGVector, slot: Int) {
        var x: Float = 0, y: Float = 0, slot: Int32 = -1
        rrfx_shake(engine, &x, &y, &slot)
        return (CGVector(dx: CGFloat(x), dy: CGFloat(y)), Int(slot))
    }

    /// The last frame's NO POWER card shake (x), for every card but the dragged one.
    public var cardFailOffset: CGFloat { CGFloat(rrfx_card_fail_offset(engine)) }

    // MARK: Tracks

    public func setHP(slot: Int, hp: Float, max: Float) { rrfx_set_hp(engine, Int32(clamping: slot), hp, max) }

    /// The bar's shown HP and its gold trail.
    public func hp(slot: Int) -> (shown: Float, trail: Float) {
        var shown: Float = 0, trail: Float = 0
        rrfx_hp(engine, Int32(clamping: slot), &shown, &trail)
        return (shown, trail)
    }

    public func setPower(slot: Int, milli: Double, refill: Double, max: Int) {
        rrfx_set_power(engine, Int32(clamping: slot), milli, refill, Int32(clamping: max))
    }

    /// The gauge's shown power, the pip flash (0…1) and the flashing pip.
    public func power(slot: Int) -> (shown: Float, flash: Float, pip: Int) {
        var shown: Float = 0, flash: Float = 0, pip: Int32 = 0
        rrfx_power(engine, Int32(clamping: slot), &shown, &flash, &pip)
        return (shown, flash, Int(pip))
    }

    // MARK: Statics

    public static func pulse(_ kind: FxPulse, clock: Double, level: FxLevel, rgb: UInt32, hovered: Bool, allowed: Bool) -> FxRing {
        var s = rrfx_ring_style()
        rrfx_pulse(pulseID(kind), clock, level == .reduced ? RRFX_LEVEL_REDUCED : RRFX_LEVEL_FULL, rgb, hovered, allowed, &s)
        return FxRing(alpha: CGFloat(s.alpha), pad: CGFloat(s.pad), thickness: CGFloat(s.thickness), radius: CGFloat(s.radius),
                      rgb: s.rgb, visible: s.visible)
    }

    /// A dragged card's lift at `progress` 0…1.
    public static func lift(_ progress: Float) -> (scale: CGFloat, raise: CGFloat) {
        var scale: Float = 1, raise: Float = 0
        rrfx_lift(progress, &scale, &raise)
        return (CGFloat(scale), CGFloat(raise))
    }

    /// How far a released card still is from home, `age` seconds after the release (1 → 0).
    public static func springBack(_ age: Float) -> CGFloat { CGFloat(rrfx_spring_back(age)) }

    /// How far below a pop its shadow sits, in points (negative: down).
    public static let popShadowDy = CGFloat(rrfx_pop_shadow_dy())

    /// A cast card's flight (`rrfx_card_flight_at`): where its face is `ageMs` after it left `start` for `end` (a target's
    /// anchor), its scale (× the hand card's size) and alpha 0…1; `done` (always when reduced): draw nothing.
    public static func cardFlight(from start: CGPoint, to end: CGPoint, ageMs: Double, level: FxLevel) -> FxCardFlight {
        var f = rrfx_card_flight()
        rrfx_card_flight_at(Float(start.x), Float(start.y), Float(end.x), Float(end.y), Float(ageMs),
                            level == .reduced ? RRFX_LEVEL_REDUCED : RRFX_LEVEL_FULL, &f)
        return FxCardFlight(center: CGPoint(x: CGFloat(f.x), y: CGFloat(f.y)), scale: CGFloat(f.scale), alpha: CGFloat(f.alpha),
                            progress: CGFloat(f.progress), done: f.done)
    }

    /// Whether `input` starts a card flight (`rrfx_card_flies`): a cast of my card (`mySlot`; nil while watching) at the full
    /// level, not let go from a drag (`dragMarkAgeMs`: how long ago this card was let go from a drag, a mark kept until my
    /// first admitted input for the card uses it up; under `castDragMarkKeep` stops it) and not the same cast again
    /// (`sinceSameCastMs`: since the last admitted input of this card by this caster; under `cardFlightRepeat` stops it).
    /// nil: none.
    public static func cardFlies(_ input: DuelFxInput, mySlot: Int?, dragMarkAgeMs: Double? = nil, sinceSameCastMs: Double? = nil,
                                 level: FxLevel) -> Bool {
        guard let mine = mySlot else { return false }
        return rrfx_card_flies(source(input.source), Int32(clamping: input.caster), Int32(clamping: mine), input.poison,
                               Float(dragMarkAgeMs ?? -1), Float(sinceSameCastMs ?? -1),
                               level == .reduced ? RRFX_LEVEL_REDUCED : RRFX_LEVEL_FULL)
    }

    /// How long a drag mark is kept at most (seconds; my first admitted input for the card uses it up), and how soon the same
    /// card by the same caster may fly again (seconds).
    public static let castDragMarkKeep = TimeInterval(RRFX_CAST_DRAG_MARK_KEEP_MS) / 1000
    public static let cardFlightRepeat = TimeInterval(RRFX_CARD_FLIGHT_REPEAT_MS) / 1000

    /// A card flight's length (seconds) and how many fly at once (a third replaces the oldest).
    public static let cardFlightDuration = TimeInterval(RRFX_CARD_FLIGHT_MS) / 1000
    public static let maxCardFlights = Int(RRFX_MAX_CARD_FLIGHTS)

    public static func word(_ word: FxWord) -> String {
        let id: Int32
        switch word {
        case .blocked: id = RRFX_WORD_BLOCKED
        case .shield: id = RRFX_WORD_SHIELD
        case .noPower: id = RRFX_WORD_NO_POWER
        case .knockOut: id = RRFX_WORD_KNOCK_OUT
        case .reflect: id = RRFX_WORD_REFLECT
        case .weaknessSuffix: id = RRFX_WORD_WEAKNESS_SUFFIX
        }
        return String(cString: rrfx_word(id))
    }

    /// A palette colour, 0xRRGGBB.
    public static func palette(_ p: FxPalette) -> UInt32 {
        let id: Int32
        switch p {
        case .gold: id = RRFX_PALETTE_GOLD
        case .hurt: id = RRFX_PALETTE_HURT
        case .heal: id = RRFX_PALETTE_HEAL
        case .block: id = RRFX_PALETTE_BLOCK
        case .warn: id = RRFX_PALETTE_WARN
        case .dropWarn: id = RRFX_PALETTE_DROP_WARN
        case .hpRed: id = RRFX_PALETTE_HP_RED
        case .trackDark: id = RRFX_PALETTE_TRACK_DARK
        case .gleam: id = RRFX_PALETTE_GLEAM
        case .white: id = RRFX_PALETTE_WHITE
        case .draw: id = RRFX_PALETTE_DRAW
        case .elementNone: id = RRFX_PALETTE_ELEMENT_NONE
        case .popShadow: id = RRFX_PALETTE_POP_SHADOW
        }
        return rrfx_palette(id)
    }

    /// An element's colour by its lowercase name (`DuelFxInput.element`); "" or unknown: no element's.
    public static func elementColor(_ element: String) -> UInt32 { rrfx_element_color(Self.element(element)) }

    /// The most drawables of `shape` one frame holds (the module's caps, `RRFX_MAX_*`): a renderer's fixed pool is this size.
    public static func maxDrawables(_ shape: FxShape) -> Int {
        switch shape {
        case .disc: return Int(RRFX_MAX_DISCS)
        case .ring: return Int(RRFX_MAX_RINGS)
        case .text: return Int(RRFX_MAX_TEXTS)
        }
    }

    /// How long a renderer keeps the point where I let a card go, for my bolt's origin (seconds; the cast's input may come
    /// after the card left the hand).
    public static let castOriginKeep = TimeInterval(RRFX_CAST_ORIGIN_KEEP_MS) / 1000

    /// The alphas (0…255) the bars and the gauge are drawn with.
    public static let hpTrackAlpha = Int(RRFX_HP_TRACK_ALPHA)
    public static let powerTrackAlpha = Int(RRFX_POWER_TRACK_ALPHA)
    public static let gleamAlpha = Int(RRFX_GLEAM_ALPHA)

    // MARK: Mapping

    private static func layer(_ l: FxLayer) -> Int32 {
        switch l {
        case .stage: return RRFX_LAYER_STAGE
        case .party: return RRFX_LAYER_PARTY
        case .overlay: return RRFX_LAYER_OVERLAY
        }
    }

    private static func layer(_ v: Int32) -> FxLayer {
        switch v {
        case RRFX_LAYER_PARTY: return .party
        case RRFX_LAYER_OVERLAY: return .overlay
        default: return .stage
        }
    }

    private static func shape(_ v: Int32) -> FxShape {
        switch v {
        case RRFX_SHAPE_RING: return .ring
        case RRFX_SHAPE_TEXT: return .text
        default: return .disc
        }
    }

    private static func source(_ s: DuelFxInput.Source) -> Int32 {
        switch s {
        case .arenaCast: return RRFX_SOURCE_ARENA_CAST
        case .arenaHit: return RRFX_SOURCE_ARENA_HIT
        case .selfCast: return RRFX_SOURCE_SELF_CAST
        case .noPower: return RRFX_SOURCE_NO_POWER
        case .tourneyHit: return RRFX_SOURCE_TOURNEY_HIT
        case .tourneyAssist: return RRFX_SOURCE_TOURNEY_ASSIST
        case .knockOut: return RRFX_SOURCE_KNOCK_OUT
        }
    }

    private static func selfEffect(_ e: DuelFxInput.SelfEffect) -> Int32 {
        switch e {
        case .cast: return RRFX_SELF_CAST
        case .heal: return RRFX_SELF_HEAL
        case .shield: return RRFX_SELF_SHIELD
        }
    }

    /// The element's lowercase name (Kotlin `DuelFxInput.elementOf`, Swift `RaidElement.rawValue`) to the module's.
    private static func element(_ name: String) -> Int32 { rrfx_element_from(name) }

    private static func pulseID(_ p: FxPulse) -> Int32 {
        switch p {
        case .weaknessHalo: return RRFX_PULSE_WEAKNESS_HALO
        case .opponentShield: return RRFX_PULSE_OPPONENT_SHIELD
        case .myShield: return RRFX_PULSE_MY_SHIELD
        case .incoming: return RRFX_PULSE_INCOMING
        case .dropRing: return RRFX_PULSE_DROP_RING
        case .targetRing: return RRFX_PULSE_TARGET_RING
        case .dragAura: return RRFX_PULSE_DRAG_AURA
        }
    }
}

/// Where a cast card's face is during its flight (`FxEngine.cardFlight`).
public struct FxCardFlight: Sendable, Equatable {
    public var center: CGPoint
    public var scale: CGFloat
    public var alpha: CGFloat
    public var progress: CGFloat
    public var done: Bool
}

/// One hand card's lift over the module's time (`rrfx_lift_step`: ease-out over `liftSeconds`, snapped when reduced). Step
/// it every frame with whether the card is raised (picked or dragged); the progress goes to `FxEngine.lift`.
public struct FxLift {
    private var track = rrfx_lift_track()
    public init() {}

    public mutating func step(raised: Bool, dt: TimeInterval, level: FxLevel) -> Float {
        rrfx_lift_step(&track, raised, Float(max(0, dt)), level == .reduced ? RRFX_LEVEL_REDUCED : RRFX_LEVEL_FULL)
    }
}
