import Foundation

/// An animated monster (Adam Fish): its clips and blinking idle, from `Animations/monster_<wireId>.json`, written by
/// tools/art/install_art.py from the approved prepared art (art/hidden_boss_adam). A monster without one keeps its static
/// art. Each sheet holds one clip's frames cropped to `crop` (a rectangle of the `canvas`-square frame, so every frame
/// keeps its place), `columns` wide, row-major from the top left.
///
/// Pure: parsing and the frame maths are unit tested. Kotlin twin: `MonsterAnimation` in android/net (same vectors).
/// Presentation only: damage, healing and phase changes come from the host's rules; a clip only follows the State.
public struct MonsterAnimation: Sendable, Equatable {
    public struct Rect: Sendable, Equatable {
        public let x: Int, y: Int, w: Int, h: Int
        public init(_ x: Int, _ y: Int, _ w: Int, _ h: Int) { self.x = x; self.y = y; self.w = w; self.h = h }
    }

    public enum Mode: String, Sendable { case warp, loop }

    /// The idle: (cell, ms) pairs, repeated (open 3250, half 83, closed 84, half 83).
    public struct Idle: Sendable, Equatable {
        public let sheet: String
        public let columns: Int
        public let crop: Rect
        public let cells: [Int]
        public let durationsMs: [Int]
        public var cycleMs: Int { durationsMs.reduce(0, +) }

        /// The cell showing `nowMs` into the idle (any time base: it repeats).
        public func cellAt(_ nowMs: Int64) -> Int {
            let cycle = Int64(cycleMs)
            guard cycle > 0 else { return cells.first ?? 0 }
            var t = nowMs % cycle
            if t < 0 { t += cycle }
            for (i, d) in durationsMs.enumerated() {
                if t < Int64(d) { return cells[i] }
                t -= Int64(d)
            }
            return cells.last ?? 0
        }

        public func cell(_ index: Int) -> Rect { Rect((index % columns) * crop.w, (index / columns) * crop.h, crop.w, crop.h) }
    }

    /// One move. While its ability winds up: `.warp` stretches frames `start`...`hit` over the wind-up (each count of a
    /// counted ability starts on its `beats` frame), so the strike shows when the host lands it; `.loop` plays
    /// `start`...`hit` at `fps` and then repeats `loopFrom`...`hit`. Once it lands, `hit` to the last frame play at `fps`.
    public struct Clip: Sendable, Equatable {
        public let id: String
        /// The ability wire id that starts it.
        public let ability: UInt32
        public let sheet: String
        public let columns: Int
        public let frameCount: Int
        public let fps: Int
        public let crop: Rect
        public let mode: Mode
        public let start: Int
        public let hit: Int
        public let loopFrom: Int
        public let beats: [Int]

        public func cell(_ frame: Int) -> Rect { Rect((frame % columns) * crop.w, (frame / columns) * crop.h, crop.w, crop.h) }

        /// The frame `elapsedMs` into a `windupMs` wind-up. `beatStartsMs`: shared `AbilityCounts.beatStartsMs`.
        public func windupFrame(elapsedMs: Int64, windupMs: Int64, beatStartsMs: [Int64]) -> Int {
            let e = max(0, elapsedMs)
            if mode == .loop {
                let f = start + Int(e * Int64(fps) / 1000)
                if f <= hit { return f }
                let len = hit - loopFrom + 1
                return len <= 0 ? hit : loopFrom + (f - loopFrom) % len
            }
            if windupMs <= 0 || e >= windupMs { return hit }
            // Piecewise linear through (0, start), each beat after the first, and (windup, hit).
            let useBeats = beats.count > 1 && beats.count == beatStartsMs.count
            var t0: Int64 = 0
            var f0 = start
            if useBeats {
                for i in 1..<beats.count {
                    let t1 = beatStartsMs[i]
                    if e < t1 { return f0 + Int(Int64(beats[i] - f0) * (e - t0) / max(1, t1 - t0)) }
                    t0 = t1
                    f0 = beats[i]
                }
            }
            return f0 + Int(Int64(hit - f0) * (e - t0) / max(1, windupMs - t0))
        }

        /// The frame `msSinceLanding` after it landed, or -1 once the clip is over (back to the idle).
        public func releaseFrame(msSinceLanding: Int64) -> Int {
            let f = hit + Int(max(0, msSinceLanding) * Int64(fps) / 1000)
            return f >= frameCount ? -1 : f
        }
    }

    public let monster: UInt32
    /// The square frame every crop is cut from (256).
    public let canvas: Int
    /// The host's display size in scene units (220).
    public let displayUnits: Int
    public let idle: Idle
    public let clips: [Clip]

    public func clipIndex(ability: UInt32) -> Int { ability == 0 ? -1 : (clips.firstIndex { $0.ability == ability } ?? -1) }
    public func clip(ability: UInt32) -> Clip? { let i = clipIndex(ability: ability); return i >= 0 ? clips[i] : nil }

    private struct Doc: Decodable {
        struct IdleDoc: Decodable { let sheet: String; let columns: Int; let crop: [Int]; let frames: [[Int]] }
        struct ClipDoc: Decodable {
            let id: String; let ability: UInt32; let sheet: String; let columns: Int; let frameCount: Int; let fps: Int
            let crop: [Int]; let mode: String; let start: Int; let hit: Int; let loopFrom: Int; let beats: [Int]
        }
        let monster: UInt32; let canvas: Int; let displayUnits: Int; let idle: IdleDoc; let clips: [ClipDoc]
    }

    /// The description, or nil when it is missing a part or unreadable (the monster then keeps its static art).
    public static func parse(_ data: Data) -> MonsterAnimation? {
        guard let d = try? JSONDecoder().decode(Doc.self, from: data) else { return nil }
        func rect(_ a: [Int]) -> Rect? { a.count == 4 ? Rect(a[0], a[1], a[2], a[3]) : nil }
        guard let idleCrop = rect(d.idle.crop), d.idle.frames.allSatisfy({ $0.count == 2 }), !d.idle.frames.isEmpty else { return nil }
        let idle = Idle(sheet: d.idle.sheet, columns: d.idle.columns, crop: idleCrop,
                        cells: d.idle.frames.map { $0[0] }, durationsMs: d.idle.frames.map { $0[1] })
        guard idle.cycleMs > 0 else { return nil }
        var clips: [Clip] = []
        for c in d.clips {
            guard let crop = rect(c.crop) else { return nil }
            clips.append(Clip(id: c.id, ability: c.ability, sheet: c.sheet, columns: c.columns, frameCount: c.frameCount, fps: c.fps,
                              crop: crop, mode: c.mode == "loop" ? .loop : .warp, start: c.start, hit: c.hit, loopFrom: c.loopFrom,
                              beats: c.beats))
        }
        return MonsterAnimation(monster: d.monster, canvas: d.canvas, displayUnits: d.displayUnits, idle: idle, clips: clips)
    }
}

/// Plays one animated monster from the States the phone (or host) gets: the clip of the ability it winds up, seeked to the
/// wind-up's progress (a phone that joins or reconnects mid-move lands on the right frame; a freeze pauses it); once the
/// move lands the rest of the clip, then the idle. An interrupted move (or a monster that died) cuts back to the idle.
/// `observe` at State rate; `pose(at:)` every frame. Kotlin twin: `MonsterAnimator` in android/net.
public final class MonsterAnimator {
    /// A move that ends more than this early was interrupted (State arrives at 10–15 Hz, so a landing is within ~100 ms).
    public static let interruptSlackMs: Int64 = 300

    public struct Pose: Equatable, Sendable {
        /// The clip index, -1 = the idle.
        public let clip: Int
        public let cell: Int
        public init(clip: Int, cell: Int) { self.clip = clip; self.cell = cell }
    }

    private enum Phase { case idle, windup, release }

    public let animation: MonsterAnimation
    private var phase = Phase.idle
    private var clip = -1
    private var msLeftAt: Int64 = 0
    private var windupMs: Int64 = 0
    private var frozen = false
    private var observedAt: Int64 = 0
    private var releaseAt: Int64 = 0
    private var beats: [Int64] = []

    public init(_ animation: MonsterAnimation) { self.animation = animation }

    /// One State: `ability` (0 = none), `msLeft` until it lands and the whole `windupMs`, at `atMs` (when the State
    /// arrived, on the clock `pose(at:)` uses). `beatStartsMs`: `AbilityCounts.beatStartsMs` for a counted move.
    public func observe(ability: UInt32, msLeft: Int64, windupMs: Int64, frozen: Bool, beatStartsMs: [Int64], atMs: Int64) {
        let index = animation.clipIndex(ability: ability)
        if index >= 0 {
            phase = .windup
            clip = index
            msLeftAt = msLeft
            self.windupMs = windupMs
            self.frozen = frozen
            observedAt = atMs
            beats = beatStartsMs
            return
        }
        if phase == .windup {
            let predictedLeft = msLeftAt - (frozen || self.frozen ? 0 : atMs - observedAt)
            if predictedLeft > Self.interruptSlackMs {
                phase = .idle
                clip = -1
            } else {
                phase = .release
                releaseAt = observedAt + msLeftAt
            }
        }
    }

    /// The pose at `nowMs` without changing anything (safe from a renderer): the same as `pose(at:)`, which also
    /// forgets a finished clip.
    public func peek(at nowMs: Int64) -> Pose {
        if phase == .windup {
            let c = animation.clips[clip]
            let left = min(max(0, msLeftAt - (frozen ? 0 : nowMs - observedAt)), max(0, msLeftAt))
            let elapsed = min(max(0, windupMs - left), max(0, windupMs))
            return Pose(clip: clip, cell: c.windupFrame(elapsedMs: elapsed, windupMs: windupMs, beatStartsMs: beats))
        }
        if phase == .release {
            let f = animation.clips[clip].releaseFrame(msSinceLanding: nowMs - releaseAt)
            if f >= 0 { return Pose(clip: clip, cell: f) }
        }
        return Pose(clip: -1, cell: animation.idle.cellAt(nowMs))
    }

    public func pose(at nowMs: Int64) -> Pose {
        if phase == .windup {
            let c = animation.clips[clip]
            let left = min(max(0, msLeftAt - (frozen ? 0 : nowMs - observedAt)), max(0, msLeftAt))
            let elapsed = min(max(0, windupMs - left), max(0, windupMs))
            return Pose(clip: clip, cell: c.windupFrame(elapsedMs: elapsed, windupMs: windupMs, beatStartsMs: beats))
        }
        if phase == .release {
            let f = animation.clips[clip].releaseFrame(msSinceLanding: nowMs - releaseAt)
            if f >= 0 { return Pose(clip: clip, cell: f) }
            phase = .idle
            clip = -1
        }
        return Pose(clip: -1, cell: animation.idle.cellAt(nowMs))
    }
}
