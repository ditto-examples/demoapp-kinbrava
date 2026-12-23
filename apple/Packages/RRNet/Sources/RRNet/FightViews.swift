import SwiftUI
import CoreText

// The phone's fight screen pieces (player fight screen plan, Task 3): trading-card style cards, the You card, the
// framed Message card, the monster panel's room background and the charcoal screen background. Every piece loads its
// PixelLab art by name when it is installed (card_frame_<kind>, card_<id>, message_frame, you_card_frame) and draws a
// stand-in until then, so installing the art needs no code change. Android's twins live in MainActivity.kt.

// MARK: Screen background

/// The fight screen's background: charcoal at the top fading to near-black (option A: #2a2a30 → #16161a at 45 % → #060607).
struct FightBackground: View {
    var body: some View {
        LinearGradient(stops: [
            .init(color: Color(red: 0x2a / 255, green: 0x2a / 255, blue: 0x30 / 255), location: 0),
            .init(color: Color(red: 0x16 / 255, green: 0x16 / 255, blue: 0x1a / 255), location: 0.45),
            .init(color: Color(red: 0x06 / 255, green: 0x06 / 255, blue: 0x07 / 255), location: 1),
        ], startPoint: .top, endPoint: .bottom)
        .ignoresSafeArea()
    }
}

// MARK: Frames

extension CardKind {
    /// A card's kind from its element (`CardKind.of`).
    init(_ element: RaidElement?) { self = CardKind.of(element: element?.rawValue) }

    /// The name banner's colour (and the stand-in picture's glow).
    var banner: Color {
        switch self {
        case .steel: Color(red: 0.81, green: 0.84, blue: 0.87)
        case .gold: Color(red: 1.0, green: 0.84, blue: 0.42)
        case .fire: Color(red: 1.0, green: 0.60, blue: 0.29)
        case .ice: Color(red: 0.62, green: 0.89, blue: 1.0)
        case .poison: Color(red: 0.60, green: 0.90, blue: 0.40)
        case .support: Color(red: 0.80, green: 0.72, blue: 1.0)
        }
    }
}

/// A PixelLab frame by id when it's installed (with its 9-slice in ui.json), else `fallback`.
struct ArtFrame<Fallback: View>: View {
    let id: String
    var pixelScale: CGFloat = 0.5
    @ViewBuilder let fallback: () -> Fallback

    static func installed(_ id: String) -> Bool { UIArt.cgImage(id) != nil && UIArt.nineSlice(id) != nil }

    var body: some View {
        if Self.installed(id) { FramePanel(id, pixelScale: pixelScale) } else { fallback() }
    }
}

/// A card's frame: `card_frame_<kind>` once installed; until then the party frame recoloured per kind.
struct KindFrame: View {
    let kind: CardKind

    /// The card frames are drawn at 0.4 pt per pixel on a phone: the border is about an eighth of a 78 pt card, as drawn,
    /// and the frame PNGs are lengthened to 195×300 px (tools/art/stretch_frames.py) so a 92–140 pt card barely stretches
    /// them. Wider cards (an iPad's, up to 132 pt) draw them larger (`CardKind.framePixelScale`), so the 9-slice isn't
    /// stretched ~1.7× across.
    static let pixelScale: CGFloat = CGFloat(CardKind.phoneFrameScale)
    /// The stand-in (`hero_card_frame`, 42 px borders) keeps its smaller scale.
    static let standInScale: CGFloat = 0.26

    /// Space inside the frame for the picture, name and rules: each border's width less the frame's inner lip (3 pt),
    /// so text never sits on the ornaments; the stand-in keeps the padding it was tuned with.
    static func contentInsets(_ kind: CardKind, scale: CGFloat = pixelScale) -> EdgeInsets {
        guard ArtFrame<EmptyView>.installed(kind.frameArt), let s = UIArt.nineSlice(kind.frameArt) else {
            return EdgeInsets(top: 10, leading: 8, bottom: 11, trailing: 8)
        }
        let lip: CGFloat = 3
        return EdgeInsets(top: s.top * scale - lip, leading: s.left * scale - lip,
                          bottom: s.bottom * scale - lip, trailing: s.right * scale - lip)
    }

    /// The frame's points per pixel for a card of `size` (`CardKind.framePixelScale`; 0.4 until the card is measured).
    static func scale(for size: CGSize) -> CGFloat {
        CGFloat(CardKind.framePixelScale(cardWidth: Double(size.width), cardHeight: Double(size.height)))
    }

    var scale: CGFloat = KindFrame.pixelScale

    var body: some View {
        ArtFrame(id: kind.frameArt, pixelScale: scale) {
            FramePanel("hero_card_frame", pixelScale: Self.standInScale).modifier(StandInTint(kind: kind))
        }
    }
}

/// Recolours the gold-and-violet party frame so each kind reads apart until its own frame is installed.
private struct StandInTint: ViewModifier {
    let kind: CardKind
    func body(content: Content) -> some View {
        switch kind {
        case .gold: content
        case .steel: content.saturation(0).brightness(0.12)
        case .fire: content.hueRotation(.degrees(-28)).saturation(1.6)
        case .ice: content.hueRotation(.degrees(165)).saturation(1.2)
        case .poison: content.hueRotation(.degrees(65)).saturation(1.3)
        case .support: content.hueRotation(.degrees(-70)).saturation(0.8)
        }
    }
}

/// The Message card's frame: `message_frame` once installed, else a drawn pixel border (warm, or the warning's colour).
struct MessageFrame: View {
    var accent: Color = Color(red: 0.88, green: 0.63, blue: 0.23)
    var flash = false

    var body: some View {
        ZStack {
            if ArtFrame<EmptyView>.installed("message_frame") {
                FramePanel("message_frame", pixelScale: 0.3)
                Rectangle().stroke(accent.opacity(0.8), lineWidth: 2).padding(5)
            } else {
                Rectangle().fill(Color.black).offset(x: 3, y: 3)
                Rectangle().fill(Color(red: 0.16, green: 0.10, blue: 0.06))
                Rectangle().strokeBorder(Color(red: 0.35, green: 0.23, blue: 0.09), lineWidth: 5)
                Rectangle().strokeBorder(accent, lineWidth: 3)
            }
            if flash { Rectangle().fill(accent.opacity(0.22)).padding(3) }
        }
        .compositingGroup()
    }
}

/// The Message card's look, shared by Raid and the Arena (Android twin: `MessageCardShell` in FightViews.kt): `content`
/// as rows (2 pt apart) inside the frame's border (`message_frame`'s 9-slice: 35 × 29 px at 0.3 pt per px), so no row
/// sits on the border or the side ornaments; the insets are fixed, so rows that grow with the text size stay inside.
/// The caller adds its gestures to the card, then `messageCardFinish()` (the frame's drop shadow room and the text cap).
struct MessageCardShell<Content: View>: View {
    let accent: Color
    @ViewBuilder let content: Content

    /// The rows' inset from the card's edges: clear of the frame's border (about 9 pt) and its side ornaments.
    static var inset: CGSize { CGSize(width: 13, height: CGFloat(FightMessage.Layout.inset)) }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) { content }
            .padding(.horizontal, Self.inset.width).padding(.vertical, Self.inset.height)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(MessageFrame(accent: accent))
    }
}

extension View {
    /// Outside a `MessageCardShell` (and its gestures): room for the frame's drop shadow, and the card's text stops
    /// growing at `PlayerView.messageTextCap` (the card is always two rows tall).
    func messageCardFinish() -> some View {
        padding(.trailing, 3).padding(.bottom, 3) // the frame's drop shadow
            .dynamicTypeSize(...PlayerView.messageTextCap)
    }
}

// MARK: Cards

/// The gem's eight-sided shape.
struct Octagon: Shape {
    func path(in r: CGRect) -> Path {
        let x = r.width * 0.3, y = r.height * 0.3
        var p = Path()
        p.move(to: CGPoint(x: r.minX + x, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX - x, y: r.minY))
        p.addLine(to: CGPoint(x: r.maxX, y: r.minY + y))
        p.addLine(to: CGPoint(x: r.maxX, y: r.maxY - y))
        p.addLine(to: CGPoint(x: r.maxX - x, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX + x, y: r.maxY))
        p.addLine(to: CGPoint(x: r.minX, y: r.maxY - y))
        p.addLine(to: CGPoint(x: r.minX, y: r.minY + y))
        p.closeSubpath()
        return p
    }
}

/// The card face's rules line never breaks inside a word (the Fold5 cover at font scale 1.3 split "shatters" as
/// "shatter / s", 2026-11-23): the text's size is cut until its longest word fits one line, and the line limit's
/// `minimumScaleFactor` then shrinks it further only to fit the lines. Android twin: `WordSafeAutoSize`.
enum CardRulesText {
    /// The text as drawn: a word joiner after each "/", so "+4/s" never breaks after its slash ("+4/ s" on a 390 pt
    /// iPhone at a large text size, 2026-11-23). Words are what spaces separate, as on Android.
    static func display(_ text: String) -> String { text.replacingOccurrences(of: "/", with: "/\u{2060}") }

    /// The width of the widest space-separated word at `size` in Pixelify (`weight`); with `wholeLine`, the whole
    /// text as one line (the name banner, which never wraps).
    static func longestWordWidth(_ text: String, size: CGFloat, weight: Font.Weight = .medium, wholeLine: Bool = false) -> CGFloat {
        let font = CTFontCreateWithName(PixelFont.name(weight) as CFString, size, nil)
        let key = NSAttributedString.Key(kCTFontAttributeName as String)
        // As drawn: no ligatures (`PixelFont.ligaturesOffTracking`).
        let noLigatures = NSAttributedString.Key(kCTLigatureAttributeName as String)
        let pieces = wholeLine ? [Substring(text)] : text.split(separator: " ")
        return pieces.map { word in
            let line = CTLineCreateWithAttributedString(NSAttributedString(string: String(word), attributes: [key: font, noLigatures: 0]))
            return CGFloat(CTLineGetTypographicBounds(line, nil, nil, nil))
        }.max() ?? 0
    }

    /// `preferred`, or smaller so the longest word (or, with `wholeLine`, the whole text) fits `width` (not below
    /// 40 %); `preferred` until the width is known.
    static func fittingSize(_ text: String, preferred: CGFloat, width: CGFloat, weight: Font.Weight = .medium,
                            wholeLine: Bool = false) -> CGFloat {
        guard width > 0 else { return preferred }
        let widest = longestWordWidth(text, size: preferred, weight: weight, wholeLine: wholeLine)
        guard widest > width else { return preferred }
        return max(preferred * 0.4, preferred * width / widest * 0.98)
    }
}

/// A card in your hand, as a trading card: the kind's pixel frame, the card's picture, the cost gem, the name banner, the
/// rules text and a tag (all text drawn live in Kinbrava Pixel). Unaffordable cards dim; the card you touch lifts and glows.
/// Used by the Raid hand and the Arena hand.
struct PlayingCard: View {
    let card: RaidCard
    let affordable: Bool
    let lifted: Bool
    /// A glowing weakness matches the card's element.
    let glowMatch: Bool
    /// Frozen monsters and a physical attack: shatter combo.
    let comboHint: Bool
    /// Shorter on short screens (PlayerLayout.tight) so the whole hand stays on screen.
    var minHeight: CGFloat = 120
    var maxHeight: CGFloat = 140
    /// The PvP Arena (1v1): a card for an ally or yourself is tagged SELF.
    var arena = false
    var rulesOverride: String? = nil
    /// Widest this card gets: `maxWidth` (Raid); the Arena's wide column and tablets give larger cards
    /// (`ArenaDuelLayout.cardMaxWidth`).
    var widthCap: CGFloat = PlayingCard.maxWidth
    /// The card's size as laid out, for the frame's pixel scale (`KindFrame.scale(for:)`).
    @State private var size: CGSize = .zero
    /// The rules box's width as laid out (its text is sized so the longest word fits: `CardRulesText`).
    @State private var rulesWidth: CGFloat = 0
    /// The rules text's size: 9 pt, growing with Dynamic Type (under the fight's cap) like `.px(size: 9)`.
    @ScaledMetric(relativeTo: .body) private var rulesSize: CGFloat = 9
    /// The name banner's width as laid out, and its text size (10 pt with Dynamic Type, like `.px(size: 10)`).
    @State private var nameWidth: CGFloat = 0
    @ScaledMetric(relativeTo: .body) private var nameSize: CGFloat = 10

    private var kind: CardKind { CardKind(card.element) }
    private var accent: Color { card.element?.color ?? kind.banner }
    private var glow: Color? { lifted ? Palette.gold : (comboHint ? RaidElement.ice.color : (glowMatch ? accent : nil)) }
    /// Widest a card gets (an iPad): still a card, not a banner.
    static let maxWidth: CGFloat = 132
    /// Short cards (a phone on its side, a closed foldable) give the rules two lines.
    private var rulesLines: Int { maxHeight < 110 ? 2 : 3 }

    var body: some View {
        VStack(spacing: 3) {
            // The picture fills a flexible box as an overlay, so it never sizes the card: a filled image reports its
            // filled size, and a frame with only a maximum takes a child's size when it's larger, which widened every
            // card (and the whole fight column) past the screen on a 390 pt iPhone 14 once the 192×160 art was in.
            Color.clear
                .frame(maxWidth: .infinity, minHeight: 14, maxHeight: .infinity)
                .overlay { picture }
                .clipped()
                .overlay(Rectangle().stroke(Color.black, lineWidth: 1.5))
                .overlay(Rectangle().stroke(Color(red: 0.78, green: 0.63, blue: 0.38), lineWidth: 0.75).padding(1.5))
            // One line, sized so the whole name fits (CardRulesText, wholeLine): never cut or split. Android twin:
            // the name's WordSafeAutoSize.
            Text(card.name)
                .font(.custom(PixelFont.name(.bold), fixedSize: CardRulesText.fittingSize(card.name, preferred: nameSize,
                                                                                          width: nameWidth - 4, weight: .bold,
                                                                                          wholeLine: true)))
                .foregroundStyle(Color(red: 0.10, green: 0.06, blue: 0.13))
                .lineLimit(1).minimumScaleFactor(0.55)
                .padding(.horizontal, 2).padding(.vertical, 1.5)
                .frame(maxWidth: .infinity)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { nameWidth = $0 }
                .background(kind.banner)
                .overlay(Rectangle().stroke(Color.black, lineWidth: 1.5))
                .layoutPriority(1)
            // Sized so its longest word fits the line (CardRulesText): it shrinks rather than split a word.
            Text(CardRulesText.display(rulesOverride ?? card.summary))
                .font(.custom(PixelFont.name(.medium), fixedSize: CardRulesText.fittingSize(rulesOverride ?? card.summary, preferred: rulesSize,
                                                                                            width: rulesWidth - 4)))
                .foregroundStyle(Color(red: 0.17, green: 0.10, blue: 0.06))
                .multilineTextAlignment(.center)
                .lineLimit(rulesLines).minimumScaleFactor(0.6)
                .padding(.horizontal, 2).padding(.vertical, 2)
                .frame(maxWidth: .infinity, minHeight: CGFloat(rulesLines) * 10 + 4)
                .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { rulesWidth = $0 }
                .background(Color(red: 0.95, green: 0.89, blue: 0.75))
                .overlay(Rectangle().stroke(Color.black, lineWidth: 1.5))
                .layoutPriority(1)
        }
        .padding(KindFrame.contentInsets(kind, scale: KindFrame.scale(for: size)))
        .frame(maxWidth: widthCap, minHeight: minHeight, maxHeight: maxHeight)
        .onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
        .background(KindFrame(kind: kind, scale: KindFrame.scale(for: size)))
        .overlay(alignment: .topLeading) { gem.offset(x: -5, y: -6) }
        .overlay(alignment: .bottom) { tag.offset(y: 5) }
        .saturation(affordable ? 1 : 0.25)
        .opacity(affordable ? 1 : 0.55)
        .brightness(lifted ? 0.06 : 0)
        // The lifted card glows strongest; a weakness match or a shatter combo glows softly.
        .shadow(color: (glow ?? .clear).opacity(lifted ? 1 : 0.75), radius: glow == nil ? 0 : (lifted ? 8 : 4))
        .shadow(color: lifted ? Palette.gold.opacity(0.7) : .clear, radius: lifted ? 3 : 0)
        .scaleEffect(lifted ? 1.06 : 1, anchor: .bottom)
        .offset(y: lifted ? -14 : 0)
        .animation(.easeOut(duration: 0.15), value: lifted)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(DuelText.cardSpoken(card, affordable: affordable))
    }

    /// The card's picture (card_<id>), or a stand-in: the kind's colour with the card's glyph.
    @ViewBuilder
    private var picture: some View {
        if let cg = CardArt.cgImage(cardID: card.cardID) {
            Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFill()
        } else {
            ZStack {
                LinearGradient(colors: [accent.opacity(0.55), Color.black.opacity(0.85)], startPoint: .top, endPoint: .bottom)
                RadialGradient(colors: [accent.opacity(0.6), .clear], center: .center, startRadius: 0, endRadius: 30)
                Image(systemName: card.element?.symbol ?? (card.isAttack ? "star.fill" : "plus.circle.fill"))
                    .font(.system(size: 18, weight: .bold))
                    .foregroundStyle(accent)
                    .shadow(color: .black, radius: 0, x: 1, y: 1)
                    .accessibilityHidden(true)
            }
        }
    }

    /// The gem grows with the text size, so the cost never spills out of it.
    @ScaledMetric(relativeTo: .body) private var gemSize: CGFloat = 25

    private var gem: some View {
        ZStack {
            Octagon().fill(Color(red: 0.91, green: 0.77, blue: 0.42)).frame(width: gemSize, height: gemSize)
            Octagon().fill(Color.black).frame(width: gemSize * 0.88, height: gemSize * 0.88)
            Octagon().fill(LinearGradient(colors: [Color(red: 0.62, green: 0.82, blue: 1), Color(red: 0.18, green: 0.50, blue: 0.85),
                                                   Color(red: 0.07, green: 0.23, blue: 0.48)], startPoint: .topLeading, endPoint: .bottomTrailing))
                .frame(width: gemSize * 0.76, height: gemSize * 0.76)
            Text("\(card.cost)").font(.px(size: 13, .heavy)).foregroundStyle(.white)
                .lineLimit(1).minimumScaleFactor(0.5)
                .frame(width: gemSize * 0.7, height: gemSize * 0.7)
                .shadow(color: .black, radius: 0, x: 1, y: 1)
        }
    }

    private var tag: some View {
        Text(CardKind.tag(element: card.element?.rawValue, target: card.target.rawValue, arena: arena))
            .font(.px(size: 7, .bold)).foregroundStyle(Palette.gold)
            .lineLimit(1).fixedSize()
            .padding(.horizontal, 4).padding(.vertical, 1)
            .background(Color.black)
            .overlay(Rectangle().stroke(Palette.gold, lineWidth: 1))
    }
}

// MARK: Monster panel

/// The room's background behind the monsters: the same art the host draws the room in (`BackgroundArt`, by wing).
/// The last known wing stays until the next is known, so a room change swaps it without a blank panel.
struct RoomBackdropView: View {
    let wing: String

    var body: some View {
        ZStack {
            if let cg = BackgroundArt.cgImage(wing: wing) {
                Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFill()
            } else {
                LinearGradient(colors: [Color(red: 0.16, green: 0.14, blue: 0.20), Color(red: 0.06, green: 0.05, blue: 0.08)],
                               startPoint: .top, endPoint: .bottom)
            }
            // Darker at the bottom, where the monsters' names and HP sit.
            LinearGradient(colors: [.clear, Color.black.opacity(0.55)], startPoint: .center, endPoint: .bottom)
        }
        .accessibilityHidden(true)
    }
}

// MARK: You card

/// You: portrait, name, status chips, your HP and power (`vitals`), in a small pixel-art card at the bottom. Cards that go
/// on yourself (`FightSection.canDropOnYou`) and potions can be dropped on it, or tapped onto it.
struct YouCard<Vitals: View>: View {
    let hero: PlayerHero
    /// A dragged or picked card or potion can go on you: dashed green outline.
    let armed: Bool
    /// A monster's charge is winding up on you.
    var targeted = false
    var compact = false
    var pops: [Pop] = []
    @ViewBuilder let vitals: () -> Vitals

    var body: some View {
        HStack(spacing: 8) {
            ZStack(alignment: .bottomTrailing) {
                PortraitBadge(id: hero.portraitID, size: compact ? 30 : 38)
                    .grayscale(hero.down ? 1 : 0)
                if hero.shielded {
                    Image(systemName: "shield.fill").font(.px(size: 9)).foregroundStyle(RaidElement.holy.color)
                }
            }
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Text("YOU" + (hero.name.isEmpty ? "" : " · " + hero.name.uppercased()))
                        .font(.px(size: 11, .bold)).foregroundStyle(Palette.slots[hero.slot % Palette.slots.count])
                        .lineLimit(1).minimumScaleFactor(0.7)
                    if hero.bot { BotTag() }
                    Spacer(minLength: 2)
                    if hero.shielded { chip("SHIELD", RaidElement.holy.color) }
                    if hero.regenTicks > 0 { chip("+×\(hero.regenTicks)", .green) }
                    if hero.ward > 0 { chip("W\(hero.ward)", .cyan) }
                    if hero.guarded { chip("GUARDED", .orange) }
                    if hero.taunting { chip("TAUNT", Palette.warn) }
                }
                vitals()
            }
        }
        .padding(.horizontal, 13).padding(.vertical, compact ? 9 : 11)
        .frame(maxWidth: .infinity)
        .background {
            ArtFrame(id: "you_card_frame", pixelScale: 0.28) { FramePanel("hero_card_frame", pixelScale: 0.28) }
        }
        .modifier(HeroLifeLook(hero: hero, compact: true))
        .overlay {
            if armed {
                Rectangle().strokeBorder(Palette.ok, style: StrokeStyle(lineWidth: 2, dash: [5, 3])).padding(-3)
                    .shadow(color: Palette.ok, radius: 4)
            }
        }
        .overlay(alignment: .top) { if targeted && !hero.down { TargetTag() } }
        .overlay { PopLayer(pops: pops.filter { $0.target == .hero(slot: hero.slot) }) }
        .contentShape(Rectangle())
    }

    private func chip(_ text: String, _ color: Color) -> some View {
        Text(text).font(.px(size: 8, .bold)).foregroundStyle(Palette.background)
            .lineLimit(1).fixedSize()
            .padding(.horizontal, 4).padding(.vertical, 1)
            .background(color, in: RoundedRectangle(cornerRadius: 3))
    }
}

/// A fixed height (full width, leading) that grows with the text size, read where the view is (so a capped
/// `dynamicTypeSize` around it applies): the Message card never clips its two lines at large text sizes.
struct ScaledHeight: ViewModifier {
    let base: CGFloat
    @ScaledMetric(relativeTo: .callout) private var scale: CGFloat = 1

    func body(content: Content) -> some View {
        content.frame(maxWidth: .infinity, minHeight: base * scale, maxHeight: base * scale, alignment: .leading)
    }
}
