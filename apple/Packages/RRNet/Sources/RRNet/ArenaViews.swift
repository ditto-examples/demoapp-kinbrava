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
                  knockedOut: o.knockedOut, shielded: o.shielded)
    }
}

/// The opponent standing in the arena: portrait (ringed in their glowing weakness), name, class, SHIELDED and their
/// weakness in a card, their HP **below** the card, and an INCOMING! badge across its top edge while their aimed card is
/// fresh. One constant height for the whole match (user, 2026-11-22: "the enemy card is growing and shrinking - it should
/// be static in height"): the badge is an overlay in a fixed `incomingReserve` above the card (never measured into the
/// column) and doesn't grow with Dynamic Type, the portrait box is always the ring's size, every status line is one line,
/// and the ring is an overlay stroke (it never moves the content). Android twin: `OpponentCardFace`.
struct OpponentCardFace: View {
    let opponent: OpponentLook?
    let incoming: RaidCard?
    /// The card's outline: gold while a card is picked (tap to cast), else INCOMING!'s element colour, else none.
    let ring: Color?
    /// A short backdrop: a smaller portrait and padding.
    var compact = false
    /// A wide column: a bigger portrait and text.
    var large = false

    /// Room kept above the card for the INCOMING! badge's upper half (the badge straddles the card's top edge).
    static let incomingReserve: CGFloat = 10

    private var portrait: CGFloat { compact ? 40 : (large ? 96 : 64) }
    private var small: CGFloat { large ? 15 : 12 }

    var body: some View {
        VStack(spacing: compact ? 3 : 5) {
            card
                .overlay(alignment: .top) { badge }
            // Their HP, below the card (the design: health under the cards), on a dark strip so it reads on any art.
            OpponentHPBar(hp: opponent?.hp ?? 0, maxHp: opponent?.maxHp ?? 1)
                .padding(.horizontal, 8).padding(.vertical, 4)
                .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 6))
        }
        .padding(.top, Self.incomingReserve)
        .accessibilityElement(children: .combine)
    }

    private var card: some View {
        HStack(spacing: compact ? 8 : 12) {
            // Always the ring's size, so the ring appearing never grows the row.
            ZStack {
                if let glow = opponent?.glow { Circle().strokeBorder(glow.color, lineWidth: 5) }
                PortraitBadge(id: opponent?.portraitID ?? 1, size: portrait)
            }
            .frame(width: portrait + 12, height: portrait + 12)
            VStack(alignment: .leading, spacing: 0) {
                Text(opponent?.name ?? "Opponent").font(.px(size: compact ? 14 : (large ? 22 : 16), .bold))
                    .foregroundStyle(Palette.text).lineLimit(1)
                let shielded = opponent?.shielded == true
                statusLine((opponent?.classID ?? "").capitalized + (shielded ? " · SHIELDED" : "") + (opponent?.tag.map { " · \($0)" } ?? ""),
                           color: shielded || opponent?.tag != nil ? Palette.gold : Palette.muted)
                if let glow = opponent?.glow {
                    statusLine("WEAK: \(glow.label.uppercased()) ×3", color: glow.color, bold: true)
                } else {
                    statusLine(opponent?.knockedOut == true ? "KNOCKED OUT" : "no weakness showing", color: Palette.muted)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(compact ? 8 : (large ? 16 : 12))
        .background(Palette.panel.opacity(0.88), in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(ring ?? Palette.muted.opacity(0.5), lineWidth: ring != nil ? 3 : 1))
    }

    /// A status line (class · SHIELDED, WEAK: … ×3): one line that shrinks to fit a narrow card (a 2v2 opponent on a
    /// 390 pt iPhone) instead of cutting the word off. Its height is always the full-size line's (a hidden line holds
    /// it), so a shrunk line never changes the card's height. Android twin: `OpponentStatusLine`.
    private func statusLine(_ text: String, color: Color, bold: Bool = false) -> some View {
        let font = Font.px(size: small, bold ? .bold : .regular)
        return Text(verbatim: "Ag").font(font).lineLimit(1).hidden()
            .frame(maxWidth: .infinity, alignment: .leading)
            .overlay(alignment: .leading) {
                Text(text).font(font).foregroundStyle(color).lineLimit(1).minimumScaleFactor(0.5)
            }
    }

    /// INCOMING! across the card's top edge, centred, its top at the reserve's top. It never grows with Dynamic Type, so
    /// it stays clear of the name line at every text size (13 + 2 pt tall compact: 5 pt into the card, padding 8;
    /// 15 + 2 pt otherwise, padding ≥ 12).
    @ViewBuilder
    private var badge: some View {
        if let card = incoming {
            Text("INCOMING! \(card.name)" + (card.element.map { " (\($0.label))" } ?? ""))
                .font(.custom(PixelFont.name(.bold), fixedSize: compact ? 11 : 13))
                .foregroundStyle(Palette.background)
                .lineLimit(1)
                .frame(height: compact ? 13 : 15)
                .padding(.horizontal, 10).padding(.vertical, 1)
                .background(card.element?.color ?? Palette.gold, in: Capsule())
                .padding(.horizontal, 12)
                .offset(y: -Self.incomingReserve)
                .accessibilityLabel("Incoming \(card.name), \(card.element?.label ?? "no element")")
        }
    }
}

/// The opponent's HP: the red bar and its numbers under it (in the text colour, on the card's dark strip).
private struct OpponentHPBar: View {
    let hp: Int
    let maxHp: Int

    var body: some View {
        VStack(alignment: .trailing, spacing: 2) {
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    RoundedRectangle(cornerRadius: 3).fill(Color.black.opacity(0.5))
                    RoundedRectangle(cornerRadius: 3).fill(Color(red: 0.85, green: 0.25, blue: 0.25))
                        .frame(width: geo.size.width * CGFloat(max(0, min(hp, maxHp))) / CGFloat(max(1, maxHp)))
                }
            }
            .frame(height: 10)
            .animation(.easeOut(duration: 0.2), value: hp)
            Text("\(NumberText.grouped(hp)) / \(NumberText.grouped(maxHp)) HP").font(.px(size: 10)).foregroundStyle(Palette.text)
                .lineLimit(1)
        }
        .accessibilityElement()
        .accessibilityLabel("\(NumberText.grouped(hp)) of \(NumberText.grouped(maxHp)) HP")
    }
}

// MARK: Party area

/// A status word on a party card (SHIELD UP, POISONED, WEAK: FIRE …) and its colour.
struct ArenaChip: Hashable {
    let text: String
    let color: Color

    /// A hero's status words in the Arena's order (your party card; the host's booth view adds KNOCKED OUT first).
    static func statuses(weakness: RaidElement, glowing: Bool, shielded: Bool, reflecting: Bool, poisoned: Bool, marked: Bool,
                         knockedOut: Bool = false) -> [ArenaChip] {
        [knockedOut ? ArenaChip(text: "KNOCKED OUT", color: Palette.warn) : nil,
         glowing ? ArenaChip(text: "WEAK: \(weakness.label.uppercased())", color: weakness.color) : nil,
         shielded ? ArenaChip(text: "SHIELD UP", color: Palette.gold) : nil,
         reflecting ? ArenaChip(text: "TAUNT: reflecting", color: Palette.gold) : nil,
         poisoned ? ArenaChip(text: "POISONED", color: Palette.warn) : nil,
         marked ? ArenaChip(text: "MARKED", color: Palette.warn) : nil].compactMap { $0 }
    }
}

/// A party member's card in `ArenaPartyArea`. Me is last in the list. Android twin: `ArenaPartyMember`.
struct ArenaPartyMember: Identifiable {
    let name: String
    let portraitID: Int
    let classID: String
    let hp: Int
    let maxHp: Int
    let powerMilli: Int
    let maxPower: Int
    let isMe: Bool
    var chips: [ArenaChip] = []
    /// Phase 5: the big card shows a watched hero (side A), not this phone's: no "(you)".
    var watched = false
    /// Phase 7 (2v2): the hero's slot (its frame is reported for drops and aim lines), the drop ring while a card is
    /// dragged, no gauge when its power isn't on the wire (my partner), dimmed while knocked out, and the screen reader's
    /// "Cast {card} on {name}" actions.
    var slot: Int? = nil
    var ring: Color? = nil
    var showsPower = true
    var dimmed = false
    var actions: [DuelCastAction] = []
    /// Phase 7: who is aiming a card at this hero now (the aim indicator on its card).
    var aimedBy: [DuelAimBadge] = []
    /// Task 6b round 2: my power now, refilled between a host-run match's States (nil: `powerMilli` as it is, the Arena's).
    var powerNow: (() -> Int?)? = nil

    var id: String { isMe ? "me" : slot.map { "slot\($0)" } ?? "\(name)·\(classID)·\(portraitID)" }
}

/// Phase 7 (2v2): a hero aiming a card at the hero whose card shows this: the caster's portrait ringed in the card's
/// element colour, fainter while the drag has just started. Android twin: `DuelAimBadge`.
struct DuelAimBadge: Equatable {
    let caster: Int
    let portraitID: Int
    let color: Color
    let progress: Double
}

/// The aim indicator: every hero aiming at this card, small portraits in a row (decoration for sight; the screen reader
/// hears INCOMING! on the card aimed at you, and the Message card's lines).
struct DuelAimBadges: View {
    let badges: [DuelAimBadge]

    var body: some View {
        HStack(spacing: 3) {
            ForEach(badges, id: \.caster) { b in
                PortraitBadge(id: b.portraitID, size: 18)
                    .overlay(Circle().strokeBorder(b.color, lineWidth: 3))
                    .opacity(0.45 + 0.55 * min(max(b.progress, 0), 1))
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// Phase 7: a screen-reader action on a hero's card, "Cast {card} on {name}".
struct DuelCastAction {
    let name: String
    let run: () -> Void
}

/// Phase 7: up to six "Cast {card} on {name}" actions on a hero's card (a hand holds four; iOS 17 has no action list
/// builder, so a fixed chain where the missing ones add nothing).
struct DuelCastActions: ViewModifier {
    let actions: [DuelCastAction]

    func body(content: Content) -> some View {
        content
            .modifier(One(action: actions[safe: 0])).modifier(One(action: actions[safe: 1])).modifier(One(action: actions[safe: 2]))
            .modifier(One(action: actions[safe: 3])).modifier(One(action: actions[safe: 4])).modifier(One(action: actions[safe: 5]))
    }

    private struct One: ViewModifier {
        let action: DuelCastAction?
        func body(content: Content) -> some View {
            if let action { content.accessibilityAction(named: Text(action.name), action.run) } else { content }
        }
    }
}

private extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}

/// Your party, under the hand: the arena's art zoomed `ArenaLayout.zoom`× from the bottom centre under a black
/// `ArenaLayout.shade` overlay, and each member as a full-width card stacked at the bottom, me last and the largest with
/// an `ArenaLayout.gaugeDp` power gauge (large: `ArenaDuelLayout.gaugeLargeDp`). 1v1 passes only me; 2v2's teammate
/// drops in above. With no members (the countdown) only the art shows. Android twin: `ArenaPartyArea`.
struct ArenaPartyArea: View {
    let stage: ArenaStage
    let members: [ArenaPartyMember]
    /// Class names and power names.
    var catalog: RaidCatalog?
    /// A wide one column (`ArenaDuelLayout.large`): bigger cards and gauge.
    var large = false
    /// Phase 7: each member card with a `slot` reports its frame, global (the duel's drops), and nil when it leaves the
    /// screen (fix round 1: a card of a layout `ViewThatFits` didn't keep never stays a drop target).
    var onFrame: ((Int, CGRect?) -> Void)? = nil
    /// Phase 7: a caption over the cards (the team's name), top left.
    var caption: String? = nil

    var body: some View {
        GeometryReader { geo in
            VStack(spacing: 0) {
                Spacer(minLength: 0)
                // Every card when they fit; in a window too short for all of them (the 2v2 mock in phone landscape) the
                // teammates above you go first, so your card and its gauge are always whole, never clipped.
                ViewThatFits(in: .vertical) {
                    ForEach(0..<members.count, id: \.self) { drop in
                        ArenaPartyStack(members: Array(members.dropFirst(drop)), height: geo.size.height, catalog: catalog, large: large,
                                        onFrame: onFrame)
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .background(ArenaArtView(wing: stage.wing, zoom: CGFloat(ArenaLayout.zoom), shade: ArenaLayout.shade))
        .overlay(alignment: .topLeading) {
            if let caption {
                Text(caption).font(.px(size: 11, .bold)).foregroundStyle(Palette.gold).lineLimit(1).onArtText()
                    .padding(.horizontal, 10).padding(.top, 4)
            }
        }
        .clipped()
        .overlay(Rectangle().strokeBorder(arenaEdge, lineWidth: 2))
    }
}

/// The party area's cards, stacked with their padding, laid out for an area `height` tall: each card picks its roomy
/// or one-row power, and its status line, from its share of that height. Its own ideal height is what the party needs
/// (`ArenaViewTests.partyFitsItsSplit` checks it is never more than the split gives).
struct ArenaPartyStack: View {
    let members: [ArenaPartyMember]
    let height: CGFloat
    var catalog: RaidCatalog?
    var large = false
    var onFrame: ((Int, CGRect?) -> Void)? = nil
    @ScaledMetric(relativeTo: .body) private var fontScale: CGFloat = 1

    static let gap: CGFloat = 6
    static let pad: CGFloat = 6

    var body: some View {
        let n = CGFloat(max(1, members.count))
        // Each member's share of the height. Roomy (the power's name and numbers on their own line over the gauge) needs
        // about 57 + 50 pt per unit of text scale; under that the power goes to one row (name, gauge, numbers), so the
        // gauge keeps its full height. Large cards: about 71 + 54. As Android.
        let share = (height - Self.pad * 2 - Self.gap * (n - 1)) / n
        let roomy = share >= (large ? 71 + 54 * fontScale : 57 + 50 * fontScale)
        // …and the status words their own line under the name.
        let chipsLine = share >= (large ? 74 + 72 * fontScale : 60 + 66 * fontScale)
        VStack(spacing: Self.gap) {
            ForEach(members) { m in
                ArenaMemberCard(member: m, roomy: roomy, chipsLine: chipsLine, catalog: catalog, large: large)
                    .opacity(m.dimmed ? 0.55 : 1)
                    .overlay {
                        if let ring = m.ring { RoundedRectangle(cornerRadius: 10).strokeBorder(ring, lineWidth: 3) }
                    }
                    .overlay(alignment: .topTrailing) { DuelAimBadges(badges: m.aimedBy).padding(6) }
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frame in
                        if let slot = m.slot { onFrame?(slot, frame) }
                    }
                    .onDisappear { if let slot = m.slot { onFrame?(slot, nil) } }
                    .modifier(DuelCastActions(actions: m.actions))
            }
        }
        .padding(Self.pad)
    }
}

/// One member's card: portrait, name (and "(you)"), class or status words, HP, and the power gauge.
struct ArenaMemberCard: View {
    /// The power gauge's height: you get `ArenaLayout.gaugeDp` (28 pt; large `ArenaDuelLayout.gaugeLargeDp`, 40), a
    /// teammate half that.
    static func gaugeHeight(isMe: Bool, large: Bool) -> CGFloat {
        CGFloat(isMe && large ? ArenaDuelLayout.gaugeLargeDp : (isMe ? ArenaLayout.gaugeDp : ArenaLayout.gaugeDp / 2))
    }


    let member: ArenaPartyMember
    let roomy: Bool
    let chipsLine: Bool
    let catalog: RaidCatalog?
    let large: Bool

    /// The power gauge at `milli` thousandths of a point.
    private func gauge(milli: Int, heroClass: RaidClass?, big: Bool) -> some View {
        PowerBarView(value: Double(milli) / 1000, max: member.maxPower, name: heroClass?.powerName ?? "Power",
                     color: heroClass?.powerColor ?? .orange, compact: !roomy,
                     pipHeight: Self.gaugeHeight(isMe: big, large: large))
    }

    var body: some View {
        let m = member
        let heroClass = catalog?.heroClass(m.classID)
        let classTitle = PlayerLabel.classTitle(classID: m.classID, catalogName: heroClass?.name)
        let name = PlayerLabel.name(name: m.name, classTitle: classTitle)
        let hpText = "\(NumberText.grouped(m.hp)) / \(NumberText.grouped(m.maxHp)) HP"
        let big = m.isMe
        HStack(spacing: large ? 14 : 10) {
            PortraitBadge(id: m.portraitID, size: big && large ? 72 : (big && roomy ? 52 : (big ? 40 : 34)))
            VStack(alignment: .leading, spacing: 3) {
                // Name and class. Status words get their own line when there's room, else they take the class's place.
                HStack(spacing: 6) {
                    Text(m.isMe && !m.watched ? "\(name) (you)" : name).font(.px(size: big && large ? 18 : (big ? 14 : 12), .bold))
                        .foregroundStyle(m.isMe ? Palette.gold : Palette.text).lineLimit(1).layoutPriority(1)
                    if m.chips.isEmpty || chipsLine {
                        Text(classTitle).font(.px(size: large ? 13 : 11)).foregroundStyle(Palette.muted).lineLimit(1)
                    } else {
                        chips
                    }
                    Spacer(minLength: 0)
                }
                if !m.chips.isEmpty && chipsLine { chips }
                HStack(spacing: 8) {
                    MemberHPBar(hp: m.hp, maxHp: m.maxHp, height: large ? 10 : 8)
                    Text(hpText).font(.px(size: large ? 13 : 11, .bold)).foregroundStyle(Palette.text).lineLimit(1).fixedSize()
                }
                // The smooth fill (iOS has no effects levels): roomy puts the power's name and numbers over a full-width
                // gauge; else one row.
                // A watched hero (phase 5): spectators get no power (Decision 4), so no gauge and no numbers.
                if !m.watched && m.showsPower {
                    if let powerNow = m.powerNow {
                        // Task 6b round 2: a host-run match's gauge fills between its States (as the Raid's bar does, on a
                        // 50 ms timeline, the Android fight clock's step); the host's next State corrects it.
                        TimelineView(.periodic(from: .now, by: 0.05)) { _ in
                            gauge(milli: powerNow() ?? m.powerMilli, heroClass: heroClass, big: big)
                        }
                    } else {
                        gauge(milli: m.powerMilli, heroClass: heroClass, big: big)
                    }
                }
            }
        }
        // One-row power (a short party, e.g. a phone on its side) takes 2 pt less above and below, so the card fits the
        // party's floor (`ArenaLayout.memberMinDp`, 88) with its 28 pt gauge.
        .padding(.horizontal, large ? 18 : 14).padding(.vertical, large ? 10 : (roomy ? 8 : 6))
        .frame(maxWidth: .infinity)
        .background {
            ArtFrame(id: "you_card_frame", pixelScale: 0.28) { FramePanel("hero_card_frame", pixelScale: 0.28) }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel((m.isMe && !m.watched ? "You, " : "") + "\(name), \(classTitle), \(hpText)")
    }

    /// The status words in one line, in their colours (cut at the end when the line is short).
    private var chips: some View {
        var text = AttributedString()
        for (i, chip) in member.chips.enumerated() {
            if i > 0 { text += AttributedString(" · ") }
            var word = AttributedString(chip.text)
            word.foregroundColor = chip.color
            text += word
        }
        return Text(text).font(.px(size: 10, .bold)).foregroundStyle(Palette.muted).lineLimit(1)
    }
}

/// A party member's HP bar (green).
private struct MemberHPBar: View {
    let hp: Int
    let maxHp: Int
    let height: CGFloat

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 3).fill(Color.black.opacity(0.55))
                RoundedRectangle(cornerRadius: 3).fill(Palette.ok)
                    .frame(width: geo.size.width * CGFloat(max(0, min(hp, maxHp))) / CGFloat(max(1, maxHp)))
            }
        }
        .frame(height: height)
    }
}

// MARK: Previews (Xcode canvas): the party area with me alone (1v1) and with a teammate (2v2). Mock members only; 2v2
// isn't played yet (spec: Stage 1).

private func previewMembers(teammate: Bool) -> [ArenaPartyMember] {
    (teammate ? [ArenaPartyMember(name: "Borin", portraitID: 9, classID: "cleric", hp: 165, maxHp: 300, powerMilli: 2_550,
                                  maxPower: 10, isMe: false)] : [])
        + [ArenaPartyMember(name: "Freya", portraitID: 1, classID: "warrior", hp: 353, maxHp: 420, powerMilli: 4_600, maxPower: 10,
                            isMe: true, chips: [ArenaChip(text: "SHIELD UP", color: Palette.gold),
                                                ArenaChip(text: "WEAK: FIRE", color: RaidElement.fire.color)])]
}

private struct PartyPreview: View {
    let teammate: Bool
    var body: some View {
        let stage = ArenaStage.forOverride("lava_bridge") ?? ArenaStage.all[0]
        let split = ArenaLayout.split(heightDp: 700, partySize: teammate ? 2 : 1, fontScale: 1, tight: false)
        ZStack(alignment: .bottom) {
            ArenaBackground.color
            ArenaPartyArea(stage: stage, members: previewMembers(teammate: teammate))
                .frame(height: CGFloat(split.party)).padding(.horizontal, 16)
        }
    }
}

#Preview("Party · 1v1") { PartyPreview(teammate: false) }
#Preview("Party · 2v2") { PartyPreview(teammate: true) }
#Preview("Opponent card · constant height") {
    let look = OpponentLook(name: "Mira", classID: "mage", portraitID: 3, hp: 180, maxHp: 300, glow: nil, knockedOut: false, shielded: false)
    let bolt = RaidCard(wireID: 2, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false, targetsAll: false)
    return HStack(alignment: .top, spacing: 12) {
        OpponentCardFace(opponent: look, incoming: nil, ring: nil)
        OpponentCardFace(opponent: look, incoming: bolt, ring: RaidElement.fire.color)
        OpponentCardFace(opponent: look, incoming: nil, ring: Palette.gold)
    }
    .padding(12).background(Color.black)
}
