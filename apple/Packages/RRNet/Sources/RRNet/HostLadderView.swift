import SwiftUI

// The booth display's bracket screen (phase 3; restyled in plan 2026-12-04 Task 7, mockup `bracket-v2.html`): the
// shared title and the next match along the top, then the sports-style bracket (`BoothBracketView`), over the pixel-art
// arena crowd (`booth_bracket`). Every word comes from the shared `Ladder.host` through `TournamentHost.ladder` / `text`;
// nothing here decides a rule, and no player id is ever shown.

/// The whole bracket screen. `lines`: the match panel's title and status line (the match called or just played), shown
/// under the ladder's next line. `rows`: the frozen bracket's rows (`TournamentHost.frozenRows`), for the portraits.
/// (Under a match result the board shows `BoothBracketView` alone.)
struct HostBracketView: View {
    let ladder: TourneyHostLadder
    let rows: [TourneyHostRow]
    let text: TourneyHostText
    var lines: [String] = []
    /// Phase 6 (Decision 4): whether a match can be corrected now (the shared `Match.correctable`, through
    /// `TournamentHost.correctionSheet`); such a card is a button that opens the CHANGE RESULT sheet (`onCorrect`).
    var correctable: ((String) -> Bool)? = nil
    var onCorrect: ((String) -> Void)? = nil

    var body: some View {
        GeometryReader { geo in
            let s = BoothStyle.scale(geo.size)
            VStack(alignment: .leading, spacing: 8 * s) {
                Text(ladder.title).font(.px(size: 22 * s, .heavy)).foregroundStyle(Palette.gold)
                    .onArtText()
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityAddTraits(.isHeader)
                ForEach(Array(([ladder.nextLine].compactMap { $0 } + lines).enumerated()), id: \.offset) { _, line in
                    Text(line).font(.px(size: 13 * s, .bold)).foregroundStyle(Palette.muted)
                        .onArtText()
                        .fixedSize(horizontal: false, vertical: true)
                }
                BoothBracketView(ladder: ladder, rows: rows, text: text, scale: s,
                                 correctable: correctable, onCorrect: onCorrect)
                    .padding(.top, 8 * s)
            }
            .padding(.horizontal, 26 * s).padding(.vertical, 22 * s)
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
        }
        .background {
            // The crowd a little darker than the other backdrops, so the cards and lines read on it.
            BoothBackdrop(art: "bracket").overlay { Color.black.opacity(0.3).ignoresSafeArea() }
        }
    }
}
