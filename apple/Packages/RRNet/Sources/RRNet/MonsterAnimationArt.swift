import Foundation
import ImageIO
import RRFormat
import SwiftUI

/// Animated monsters (Adam Fish): the description and its sheets from `Resources/Animations` (tools/art/install_art.py),
/// decoded once, off the main thread, and kept for the app's life (a few MB: frames are cropped to the figure).
/// A monster without a description (`hasAnimation` false) keeps its static `MonsterArt`. Until the sheets are decoded,
/// `loaded` is nil and the tile shows the static sprite (the same idle frame).
public enum MonsterAnimations {
    /// One animated monster, decoded: each clip's sheet and every frame as a crop of it (no copy of the pixels).
    public final class Loaded: @unchecked Sendable {
        public let animation: MonsterAnimation
        public let idleSheet: CGImage
        public let clipSheets: [CGImage]
        /// Frames by cell, cropped from the sheets once (`CGImage.cropping` shares the sheet's decoded pixels).
        public let idleFrames: [CGImage]
        public let clipFrames: [[CGImage]]

        init?(_ animation: MonsterAnimation) {
            guard let idle = MonsterAnimations.decode(animation.idle.sheet) else { return nil }
            var sheets: [CGImage] = []
            var frames: [[CGImage]] = []
            for clip in animation.clips {
                guard let sheet = MonsterAnimations.decode(clip.sheet) else { return nil }
                sheets.append(sheet)
                frames.append((0..<clip.frameCount).compactMap { sheet.cropping(to: Self.rect(clip.cell($0))) })
                guard frames.last?.count == clip.frameCount else { return nil }
            }
            let cells = (animation.idle.cells.max() ?? 0) + 1
            let idleFrames = (0..<cells).compactMap { idle.cropping(to: Self.rect(animation.idle.cell($0))) }
            guard idleFrames.count == cells else { return nil }
            self.animation = animation
            idleSheet = idle
            clipSheets = sheets
            self.idleFrames = idleFrames
            clipFrames = frames
        }

        static func rect(_ r: MonsterAnimation.Rect) -> CGRect { CGRect(x: r.x, y: r.y, width: r.w, height: r.h) }

        /// The image and its place on the canvas (in canvas pixels, top-left origin) for a pose.
        public func frame(_ pose: MonsterAnimator.Pose) -> (image: CGImage, crop: MonsterAnimation.Rect) {
            if pose.clip >= 0, pose.clip < clipFrames.count {
                let frames = clipFrames[pose.clip]
                return (frames[min(max(0, pose.cell), frames.count - 1)], animation.clips[pose.clip].crop)
            }
            return (idleFrames[min(max(0, pose.cell), idleFrames.count - 1)], animation.idle.crop)
        }
    }

    private final class Store: @unchecked Sendable {
        let lock = NSLock()
        var descriptions: [UInt32: MonsterAnimation?] = [:]
        var loaded: [UInt32: Loaded] = [:]
        var loading: Set<UInt32> = []
    }
    private static let store = Store()

    /// The monster's description, or nil when it has none (read once per wire id).
    public static func description(wireID: UInt32) -> MonsterAnimation? {
        store.lock.lock(); defer { store.lock.unlock() }
        if let known = store.descriptions[wireID] { return known }
        var parsed: MonsterAnimation?
        if let url = Bundle.module.url(forResource: "monster_\(wireID)", withExtension: "json", subdirectory: "Animations"),
           let data = try? Data(contentsOf: url) {
            parsed = MonsterAnimation.parse(data)
        }
        store.descriptions[wireID] = parsed
        return parsed
    }

    public static func hasAnimation(wireID: UInt32) -> Bool { description(wireID: wireID) != nil }

    /// The decoded sheets, or nil while they're still decoding (the first call starts that, off the main thread;
    /// the next State refresh, at 10–15 Hz, picks them up).
    public static func loaded(wireID: UInt32) -> Loaded? {
        guard let animation = description(wireID: wireID) else { return nil }
        store.lock.lock()
        if let l = store.loaded[wireID] { store.lock.unlock(); return l }
        let start = !store.loading.contains(wireID)
        store.loading.insert(wireID)
        store.lock.unlock()
        if start {
            DispatchQueue.global(qos: .userInitiated).async {
                let l = Loaded(animation)
                store.lock.lock()
                store.loaded[wireID] = l
                if l == nil { store.loading.remove(wireID) }
                store.lock.unlock()
                if l == nil { AppLog.log("animation \(wireID): sheets missing or unreadable", level: .error) }
            }
        }
        return nil
    }

    /// Decodes a sheet now (ShouldCacheImmediately), so drawing a frame never decodes.
    static func decode(_ file: String) -> CGImage? {
        let name = (file as NSString).deletingPathExtension
        guard let url = Bundle.module.url(forResource: name, withExtension: "png", subdirectory: "Animations"),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCacheImmediately: true] as CFDictionary)
    }
}

/// Always Rock's beats for an animator, asked of the catalog (shared `AbilityCounts`) only when the move or its wind-up
/// changes, not every frame.
final class BeatCache {
    private var key: (UInt32, Int64) = (0, -1)
    private var beats: [Int64] = []

    func beats(_ catalog: RaidCatalog?, ability: UInt32, windupMs: Int64) -> [Int64] {
        guard ability != 0, let catalog, (catalog.abilities[ability]?.counts ?? 0) > 0 else { return [] }
        if key != (ability, windupMs) {
            key = (ability, windupMs)
            beats = catalog.beatStartsMs(ability, windupMs)
        }
        return beats
    }
}

/// A phone's animated monster: the current frame of `monster`'s clip (or blinking idle), drawn on one Canvas at the
/// display's frame rate (capped at 30 Hz; the clips are 12 fps), with hard pixels. The frame follows the State: a
/// telegraph's clip seeks to the wind-up's progress, so a phone that joins or reconnects mid-move lands on it.
struct AnimatedMonsterArt: View {
    let monster: PlayerMonster
    /// When the State with `monster` arrived.
    let receivedAt: Date
    let loaded: MonsterAnimations.Loaded
    let catalog: RaidCatalog?
    /// The tile's player, made once for the view's life (`StateObject` evaluates its initial value once, so a parent
    /// refresh at State rate makes no throwaway animator).
    @StateObject private var player: Player

    /// Owns the animator and the beat cache; States go in through `observe` (outside rendering), the renderer only peeks.
    final class Player: ObservableObject {
        let animator: MonsterAnimator
        let beats = BeatCache()
        init(_ animation: MonsterAnimation) { animator = MonsterAnimator(animation) }
    }

    /// One State's worth of what the clip follows.
    private struct Observation: Equatable {
        let ability: UInt32, msLeft: Int64, windupMs: Int64, frozen: Bool, atMs: Int64
    }

    init(monster: PlayerMonster, receivedAt: Date, loaded: MonsterAnimations.Loaded, catalog: RaidCatalog?) {
        self.monster = monster; self.receivedAt = receivedAt; self.loaded = loaded; self.catalog = catalog
        _player = StateObject(wrappedValue: Player(loaded.animation))
    }

    private static func ms(_ date: Date) -> Int64 { Int64(date.timeIntervalSinceReferenceDate * 1000) }

    private var observation: Observation {
        Observation(ability: monster.alive ? monster.ability : 0, msLeft: Int64(monster.abilityMs),
                    windupMs: Int64(monster.abilityWindupMs), frozen: monster.frozen, atMs: Self.ms(receivedAt))
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30)) { context in
            Canvas { gc, size in
                // Read-only here: `peek` changes nothing.
                let (image, crop) = loaded.frame(player.animator.peek(at: Self.ms(context.date)))
                let side = min(size.width, size.height)
                let scale = side / CGFloat(loaded.animation.canvas)
                let origin = CGPoint(x: (size.width - side) / 2, y: (size.height - side) / 2)
                let rect = CGRect(x: origin.x + CGFloat(crop.x) * scale, y: origin.y + CGFloat(crop.y) * scale,
                                  width: CGFloat(crop.w) * scale, height: CGFloat(crop.h) * scale)
                gc.draw(Image(decorative: image, scale: 1).interpolation(.none), in: rect)
            }
        }
        .aspectRatio(1, contentMode: .fit)
        // Each new State (10–15 Hz) goes to the animator here, outside rendering.
        .onChange(of: observation, initial: true) { _, o in
            player.animator.observe(ability: o.ability, msLeft: o.msLeft, windupMs: o.windupMs, frozen: o.frozen,
                                    beatStartsMs: player.beats.beats(catalog, ability: o.ability, windupMs: o.windupMs), atMs: o.atMs)
        }
        .accessibilityHidden(true)
    }
}
