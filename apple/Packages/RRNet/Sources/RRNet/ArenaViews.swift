import SwiftUI

// The PvP Arena's look (design docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md, Stage 1): the flat screen
// background, the arena backdrop the opponent stands in, the opponent card, the Arena's Message card, and the party area
// (the same art zoomed from below) with your card and its big power gauge. Presentation only. The duel's layout and
// gestures live in ArenaView.swift. Android twins: ArenaViews.kt and the Arena section of MainActivity.kt.

/// The Arena's screen background in every phase (lobby, connecting, duel, results): one flat colour, #16161A (user,
/// 2026-11-23; Android `ArenaBackgroundColor`). Raid keeps its gradient (`FightBackground`).
struct ArenaBackground: View {
    static let color = Color(red: 0x16 / 255, green: 0x16 / 255, blue: 0x1a / 255)
    var body: some View { Self.color.ignoresSafeArea() }
}

/// The arenas' frame line (the mockup's brown border).
let arenaEdge = Color(red: 0x6b / 255, green: 0x4a / 255, blue: 0x29 / 255)
/// The Message card's default accent (Raid's, with nothing urgent to say).
let arenaMessageAmber = Color(red: 0.88, green: 0.63, blue: 0.23)

// MARK: Art

/// An arena's art (`background_arena_<id>.png`, by `ArenaStage.wing`), filling its box: `zoom` × from the bottom centre
/// (the party area) under a black `shade` overlay. The dark gradient when the art is missing. Unlike Raid's
/// `RoomBackdropView`, no bottom gradient: the party area's shade is exactly black `ArenaLayout.shade` (Task 2 ruling).
struct ArenaArtView: View {
    let wing: String
    var zoom: CGFloat = 1
    var shade: Double = 0

    var body: some View {
        Color.clear
            .overlay(alignment: zoom == 1 ? .center : .bottom) {
                if let cg = BackgroundArt.cgImage(wing: wing) {
                    Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFill()
                        .scaleEffect(zoom, anchor: .bottom)
                } else {
                    LinearGradient(colors: [Color(red: 0.16, green: 0.14, blue: 0.20), Color(red: 0.06, green: 0.05, blue: 0.08)],
                                   startPoint: .top, endPoint: .bottom)
                }
            }
            .overlay { if shade > 0 { Color.black.opacity(shade) } }
            .clipped()
            .accessibilityHidden(true)
    }
}

/// Text drawn straight on the arena art: a hard dark drop shadow (no blur, pixel style) keeps it readable on any backdrop.
extension View {
    func onArtText() -> some View { shadow(color: .black, radius: 0, x: 0, y: 1.5) }
}

// MARK: Message card

/// The Arena's Message card: Raid's frame (`MessageCardShell`) with up to two lines (`ArenaMessage`), always two rows
/// tall like Raid's; the first line in `firstColor` and bold, the second muted. Its text stops growing at
/// `PlayerView.messageTextCap`, as Raid's. Android twin: `ArenaMessageCard`.
struct ArenaMessageCard: View {
    let lines: [String]
    var accent: Color = arenaMessageAmber
    var firstColor: Color = Palette.text

    var body: some View {
        MessageCardShell(accent: accent) {
            row(0, base: PlayerView.firstRowHeight)
            row(1, base: PlayerView.secondRowHeight)
        }
        .accessibilityElement(children: .combine)
        .messageCardFinish()
    }

    private func row(_ i: Int, base: CGFloat) -> some View {
        Group {
            if i < lines.count {
                Text(lines[i]).font(i == 0 ? .px(.callout, .bold) : .px(.callout))
                    .foregroundStyle(i == 0 ? firstColor : Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.6)
            } else {
                Color.clear
            }
        }
        .modifier(ScaledHeight(base: base))
    }
}

// MARK: Opponent card

/// What the opponent card shows, without state. Android twin: `OpponentLook`.
struct OpponentLook: Equatable {
    let name: String
    let classID: String
    let portraitID: Int
    let hp: Int
    let maxHp: Int
    let glow: RaidElement?
    let knockedOut: Bool
    let shielded: Bool
    /// Phase 7 (2v2): one more status word after the class ("GUARDED", shared text); nil in 1v1.
    var tag: String? = nil

    init(name: String, classID: String, portraitID: Int, hp: Int, maxHp: Int, glow: RaidElement?, knockedOut: Bool, shielded: Bool,
         tag: String? = nil) {
        self.name = name; self.classID = classID; self.portraitID = portraitID; self.hp = hp; self.maxHp = maxHp
        self.glow = glow; self.knockedOut = knockedOut; self.shielded = shielded; self.tag = tag
    }

    init(_ o: ArenaOpponent) {
        self.init(name: o.name, classID: o.classID, portraitID: o.portraitID, hp: o.hp, maxHp: o.maxHp, glow: o.glow,
                  knockedOut: o.knockedOut, shielded: o.shielded, tag: o.effects.isEmpty ? nil : o.effects)
    }
}

// MARK: Party area

/// A status word on a party card (SHIELD UP, POISONED, WEAK: FIRE …) and its colour.
struct ArenaChip: Hashable {
    let text: String
    let color: Color

    /// A hero's status words in the Arena's order (your party card; the host's booth view adds KNOCKED OUT first).
    static func statuses(weakness: RaidElement, glowing: Bool, shielded: Bool, reflecting: Bool, poisoned: Bool, marked: Bool,
                         knockedOut: Bool = false, effects: String = "") -> [ArenaChip] {
        [knockedOut ? ArenaChip(text: "KNOCKED OUT", color: Palette.warn) : nil,
         effects.isEmpty ? nil : ArenaChip(text: effects, color: Palette.gold),
         glowing ? ArenaChip(text: "WEAK: \(weakness.label.uppercased())", color: weakness.color) : nil,
         shielded ? ArenaChip(text: "SHIELD UP", color: Palette.gold) : nil,
         reflecting ? ArenaChip(text: "TAUNT: reflecting", color: Palette.gold) : nil,
         poisoned ? ArenaChip(text: "POISONED", color: Palette.warn) : nil,
         marked ? ArenaChip(text: "MARKED", color: Palette.warn) : nil].compactMap { $0 }
    }
}

/// Phase 7 (2v2): a hero aiming a card at the hero whose card shows this: the caster's portrait ringed in the card's
/// element colour, fainter while the drag has just started. Android twin: `DuelAimBadge`.
struct DuelAimBadge: Equatable {
    let caster: Int
    let portraitID: Int
    let color: Color
    let progress: Double
}

/// Phase 7: a screen-reader action on a hero's card, "Cast {card} on {name}".
struct DuelCastAction {
    let name: String
    let run: () -> Void
}

/// The party card's power gauge height, shared by the duel scene (`DuelCardNodes`) and its tests.
enum ArenaMemberCard {
    /// The power gauge's height: you get `ArenaLayout.gaugeDp` (28 pt; large `ArenaDuelLayout.gaugeLargeDp`, 40), a
    /// teammate half that.
    static func gaugeHeight(isMe: Bool, large: Bool) -> CGFloat {
        CGFloat(isMe && large ? ArenaDuelLayout.gaugeLargeDp : (isMe ? ArenaLayout.gaugeDp : ArenaLayout.gaugeDp / 2))
    }
}
