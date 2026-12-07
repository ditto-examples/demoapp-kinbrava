import SwiftUI

// The booth's champion screen (plan 2026-12-04 Task 7; spec section 3, "The champion"; owner-approved mockup
// `bracket-champion.html`, right half): the done view. It replaces the final's result the moment the tournament is done
// and stays until NEW TOURNAMENT, CANCEL or RAID. "CHAMPION" in 1v1, "CHAMPIONS" in 2v2 (shared `HostText.championTitle` /
// `championsTitle`), a gold-framed card per
// winner (portrait, hero name, class; both members in 2v2) and the final's line (shared `Ladder.championsLine`), over the
// `booth_champion` throne room. CHANGE RESULT of the final stays here (the same sheet as the sidebar's and the
// bracket's), greyed while a staff change saves.

struct BoothChampionView: View {
    /// The winners, from the frozen bracket (`BracketPeople.champions`, by the final's player ids); empty when
    /// they can't be found.
    let champions: [TourneyHostRow]
    /// The champion's name from the ladder, shown alone when `champions` is empty.
    let championName: String?
    /// "Vex & Mara beat Kai & Juno in the final"; nil while it can't be read.
    let line: String?
    let text: TourneyHostText
    /// A 2v2 tournament: a team won ("CHAMPIONS"); in 1v1 one hero did ("CHAMPION").
    let twoVTwo: Bool
    /// CHANGE RESULT of the final: nil when it can't be changed now.
    var onChangeResult: (() -> Void)? = nil
    var locked = false
    var saving: String? = nil

    var body: some View {
        GeometryReader { geo in
            let s = BoothStyle.scale(geo.size)
            let wide = geo.size.width > geo.size.height
            // Each card about a fifth of the width (a quarter in portrait), and never so tall that the screen overflows.
            let cardW = min(geo.size.width * (wide ? 0.2 : 0.3), geo.size.height * 0.3, 260 * s)
            VStack(spacing: 22 * s) {
                Spacer(minLength: 0)
                Text(twoVTwo ? text.championsTitle : text.championTitle).font(.px(size: 40 * s, .heavy)).foregroundStyle(Palette.gold)
                    .tracking(3 * s)
                    .shadow(color: .black, radius: 0, x: 0, y: 3 * s)
                    .lineLimit(1).minimumScaleFactor(0.5)
                    .accessibilityAddTraits(.isHeader)
                HStack(alignment: .top, spacing: cardW * 0.18) {
                    if champions.isEmpty {
                        if let championName { nameOnly(championName, s) }
                    } else {
                        ForEach(champions) { c in card(c, width: cardW, s) }
                    }
                }
                if let line {
                    Text(line).font(.px(size: 15 * s, .bold)).foregroundStyle(Palette.muted)
                        .multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                        .onArtText()
                }
                Spacer(minLength: 0)
                staff(s)
            }
            .padding(.horizontal, 26 * s).padding(.vertical, 22 * s)
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .background { BoothBackdrop(art: "champion") }
    }

    /// A champion's gold-framed card: the portrait, the hero name, the class.
    private func card(_ c: TourneyHostRow, width: CGFloat, _ s: CGFloat) -> some View {
        BoothCard(highlight: Palette.gold, scale: s, padding: 14 * s) {
            VStack(spacing: 8 * s) {
                PortraitBadge(id: c.portraitID > 0 ? c.portraitID : 1, size: width * 0.62)
                Text(c.name).font(.px(size: 19 * s, .heavy)).foregroundStyle(Palette.gold)
                    .lineLimit(1).minimumScaleFactor(0.6)
                Text(c.className).font(.px(size: 13 * s)).foregroundStyle(Palette.muted)
                    .lineLimit(1).minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity)
        }
        .background {
            RoundedRectangle(cornerRadius: 8 * s).fill(Palette.gold.opacity(0.25)).padding(-4 * s).blur(radius: 5 * s)
        }
        .frame(width: width)
        .accessibilityElement(children: .combine)
    }

    private func nameOnly(_ name: String, _ s: CGFloat) -> some View {
        BoothCard(highlight: Palette.gold, scale: s, padding: 18 * s) {
            Text(name).font(.px(size: 24 * s, .heavy)).foregroundStyle(Palette.gold)
                .multilineTextAlignment(.center).frame(maxWidth: .infinity)
        }
        .frame(maxWidth: 420 * s)
    }

    /// CHANGE RESULT of the final, bottom right, with the saving line while a staff change lands.
    @ViewBuilder
    private func staff(_ s: CGFloat) -> some View {
        if onChangeResult != nil || saving != nil {
            HStack(spacing: 10 * s) {
                Spacer(minLength: 0)
                if let saving {
                    Text(saving).font(.px(size: 12 * s, .bold)).foregroundStyle(Palette.warn).onArtText()
                }
                if let onChangeResult {
                    PixelButton(text.changeResult, compact: true, tint: Palette.text, action: onChangeResult)
                        .disabled(locked)
                        .fixedSize()
                }
            }
        }
    }
}
