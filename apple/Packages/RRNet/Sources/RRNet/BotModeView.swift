import SwiftUI

// Bot mode (docs/superpowers/specs/2026-11-18-demo-bots-design.md): the header badge (its settings are in
// System Configuration, SystemConfigView.swift), and the "finger" that acts out each bot move on screen. Twin of Android's BotMode.kt.

/// "BOT" in the header while bot mode is on; tap it to open System Configuration (change or stop the bot).
struct BotBadge: View {
    let level: BotLevel
    /// The fight's one-line header: smaller.
    var compact = false
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            Text("BOT").font(.px(size: compact ? 10 : 14, .heavy)).foregroundStyle(Palette.gold)
                .padding(.horizontal, compact ? 5 : 8).padding(.vertical, compact ? 2 : 4)
                .background(Palette.gold.opacity(0.18), in: RoundedRectangle(cornerRadius: 6))
                .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(Palette.gold, lineWidth: 2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Bot mode on, \(level.rawValue). Tap to change or stop.")
    }
}

/// Where the bot's finger is, and how far a dragged card has moved, for one gesture.
enum BotFinger {
    static let fadeMs: Int64 = 260

    /// The finger (global) for `g` at `now`, from `from` to `to`, with the gesture's wobble. Nil when it's over.
    static func at(_ g: BotGestureSnapshot, now: Int64, from: CGRect, to: CGRect?) -> CGPoint? {
        guard now >= g.startMs, now <= g.releaseMs + fadeMs else { return nil }
        let start = CGPoint(x: from.midX, y: from.midY)
        let end = to.map { CGPoint(x: $0.midX, y: $0.midY) } ?? start
        let t: Double = now <= g.pressMs ? 0 : (now >= g.releaseMs ? 1 : Double(now - g.pressMs) / Double(max(1, g.releaseMs - g.pressMs)))
        let eased = t * t * (3 - 2 * t)
        // Same size on both platforms: a share of the card's width plus a fixed 100 pt/dp, doubled.
        let wobble = BotClock.wobble(seed: g.wobbleSeed, t: t) * (from.width + 100) * 2
        return CGPoint(x: start.x + (end.x - start.x) * eased + wobble, y: start.y + (end.y - start.y) * eased)
    }

    /// How far the dragged card or potion is from its place (while dragging), else nil.
    static func drag(_ g: BotGestureSnapshot, now: Int64, item: CGRect, to: CGRect?) -> CGSize? {
        guard g.kind == .card || g.kind == .potion, now >= g.pressMs, now < g.releaseMs,
              let p = at(g, now: now, from: item, to: to) else { return nil }
        return CGSize(width: p.x - item.midX, height: p.y - item.midY)
    }

    /// The finger is on the card but hasn't dragged yet: the card lifts.
    static func pressing(_ g: BotGestureSnapshot, now: Int64) -> Bool { now >= g.startMs && now < g.pressMs }
}

/// The bot's finger: a soft touch dot at `point` (in this view's space).
struct BotFingerDot: View {
    let point: CGPoint
    let pressed: Bool
    let missed: Bool

    var body: some View {
        ZStack {
            Circle().fill(Color.white.opacity(pressed ? 0.22 : 0.12)).frame(width: 66, height: 66)
            Circle().fill(Color.white.opacity(0.55)).frame(width: 44, height: 44)
            Circle().strokeBorder(missed ? Palette.warn : Palette.gold, lineWidth: 2).frame(width: 44, height: 44)
        }
        .position(point)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// The small "BOT" tag on a host bot's party and lobby cards.
struct BotTag: View {
    /// The tag's word (the tournament board passes the shared rule's).
    var title = "BOT"

    var body: some View {
        Text(title).font(.px(size: 8, .heavy)).foregroundStyle(Palette.background)
            .padding(.horizontal, 4).padding(.vertical, 1)
            .background(Palette.gold.opacity(0.85), in: RoundedRectangle(cornerRadius: 3))
            .accessibilityLabel("bot")
    }
}
