import Foundation
import Testing
import RRFormat

/// The 16 arenas, the Arena's Message card lines and the screen split.
/// Kotlin twin: `ArenaStageTest` in android/net (same vectors).
struct ArenaStageTests {
    @Test func sixteenStagesInSpecOrder() {
        #expect(ArenaStage.all.count == 16)
        #expect(ArenaStage.all.first?.id == "colosseum"); #expect(ArenaStage.all.last?.id == "pirate_deck")
        #expect(ArenaStage.all[3].name == "Lava Bridge"); #expect(ArenaStage.all[3].wing == "arena_lava_bridge")
    }

    @Test func seedPicksModSixteen() {
        #expect(ArenaStage.forSeed(0).id == "colosseum"); #expect(ArenaStage.forSeed(19).id == "lava_bridge")
        #expect(ArenaStage.forSeed(-1).id == "pirate_deck"); #expect(ArenaStage.forSeed(777_777) == ArenaStage.forSeed(777_777))
    }

    @Test func overrideWinsUnlessUnknown() {
        #expect(ArenaStage.pick(seed: 0, override: "spider_nest").id == "spider_nest")
        #expect(ArenaStage.pick(seed: 0, override: "nope").id == "colosseum"); #expect(ArenaStage.forOverride(nil) == nil)
    }

    @Test func countdownLineNamesTheArena() {
        #expect(ArenaMessage.lines(phase: .countdown, stage: ArenaStage.all[3], countdownS: 3, opponentName: "Mira", lastLine: nil).first == "Lava Bridge — 3")
    }

    @Test func liveLineUsesHeroNameNeverSlot() {
        let l = ArenaMessage.lines(phase: .live, stage: ArenaStage.all[0], countdownS: 0, opponentName: "Mira", lastLine: nil)
        #expect(l.first == "Drag a card onto Mira")
        #expect(l.allSatisfy { $0.range(of: #"\bP\d\b"#, options: .regularExpression) == nil })
    }

    @Test func splitSumsAndKeepsGauge() {
        for h in [600, 700, 880] { for p in 1...2 { for f in [1.0, 1.3] { for t in [false, true] {
            let s = ArenaLayout.split(heightDp: h, partySize: p, fontScale: f, tight: t)
            #expect(h == s.message + s.backdrop + s.actions + s.hand + s.party); #expect(s.actions == 0)
            #expect(s.party >= p * ArenaLayout.gaugeDp + 60, "party too small at \(h)/\(p)/\(f)/\(t)")
        } } } }
    }

    /// Exact numbers, the same in the Kotlin twin: room to spare, the cover screen at 1.3, and a squeeze.
    @Test func splitVectors() {
        #expect(ArenaLayout.split(heightDp: 600, partySize: 1, fontScale: 1.3, tight: true) == ArenaSplit(message: 81, backdrop: 271, actions: 0, hand: 128, party: 120))
        #expect(ArenaLayout.split(heightDp: 880, partySize: 2, fontScale: 1.0, tight: false) == ArenaSplit(message: 62, backdrop: 426, actions: 0, hand: 152, party: 240))
        #expect(ArenaLayout.split(heightDp: 400, partySize: 2, fontScale: 1.3, tight: true) == ArenaSplit(message: 81, backdrop: 15, actions: 0, hand: 128, party: 176))
        // The hand follows PlayerLayout.tight, not the height: the same 700 both ways.
        #expect(ArenaLayout.split(heightDp: 700, partySize: 1, fontScale: 1.0, tight: false) == ArenaSplit(message: 62, backdrop: 366, actions: 0, hand: 152, party: 120))
        #expect(ArenaLayout.split(heightDp: 700, partySize: 1, fontScale: 1.0, tight: true) == ArenaSplit(message: 62, backdrop: 390, actions: 0, hand: 128, party: 120))
    }

    private let stage = ArenaStage.all[0]

    @Test func lobbyNoneYetOnlyWithNoOpenMatch() {
        #expect(ArenaMessage.lines(phase: .lobby, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil, openCount: 0)
                == ["OPEN MATCHES NEARBY", "None yet. Create one, or wait for someone nearby to."])
        #expect(ArenaMessage.lines(phase: .lobby, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil, openCount: 2) == ["OPEN MATCHES NEARBY"])
    }

    @Test func waitingNamesTheMatch() {
        #expect(ArenaMessage.lines(phase: .waiting, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil, matchId: "K7QX")
                == ["Match K7QX", "Waiting for an opponent to join…"])
        #expect(ArenaMessage.lines(phase: .waiting, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil) == ["Waiting for an opponent to join…"])
    }

    @Test func resultCarriesDetail() {
        #expect(ArenaMessage.lines(phase: .won, stage: stage, countdownS: 0, opponentName: "Mira", lastLine: nil, detail: "You 120/200 HP · Mira 0/180 HP")
                == ["VICTORY", "You 120/200 HP · Mira 0/180 HP"])
        #expect(ArenaMessage.lines(phase: .lost, stage: stage, countdownS: 0, opponentName: "Mira", lastLine: nil) == ["DEFEAT"])
        #expect(ArenaMessage.lines(phase: .draw, stage: stage, countdownS: 0, opponentName: "Mira", lastLine: nil, detail: "x") == ["DRAW", "x"])
    }

    @Test func liveSelectedAsksForTheTap() {
        #expect(ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0, opponentName: "Mira", lastLine: nil, selected: true) == ["Now tap your opponent"])
        #expect(ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0, opponentName: "Mira", lastLine: "Fireball hit Mira", selected: true)
                == ["Fireball hit Mira", "Now tap your opponent"])
    }

    @Test func missingNameFallsBack() {
        #expect(ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil) == ["Drag a card onto your opponent"])
        #expect(ArenaMessage.lines(phase: .live, stage: stage, countdownS: 0, opponentName: "  ", lastLine: nil) == ["Drag a card onto your opponent"])
        #expect(ArenaMessage.lines(phase: .connecting, stage: stage, countdownS: 0, opponentName: nil, lastLine: nil).first == "Opponent: …")
    }
}

/// The LIVE Message card's first line: the newer feedback by `seq`. Kotlin twin: `ArenaFeedbackTest`.
struct ArenaFeedbackTests {
    private struct F: Equatable { let text: String; let seq: Int }
    private let hit = F(text: "Mira hit you with Firebolt: 42", seq: 5)
    private let cast = F(text: "Shield Wall!", seq: 4)

    @Test func newerSeqWins() {
        #expect(ArenaFeedback.newest(hit: hit, result: cast, seq: \.seq) == hit)
        #expect(ArenaFeedback.newest(hit: hit, result: F(text: cast.text, seq: 6), seq: \.seq) == F(text: cast.text, seq: 6))
    }
    @Test func eitherAloneAndNeither() {
        #expect(ArenaFeedback.newest(hit: hit, result: nil, seq: \.seq) == hit)
        #expect(ArenaFeedback.newest(hit: nil, result: cast, seq: \.seq) == cast)
        #expect(ArenaFeedback.newest(hit: nil as F?, result: nil, seq: \.seq) == nil)
    }
}

/// The duel's sizes (ArenaDuelLayout): always one column; a tablet fills the width; a short window stays usable.
/// Kotlin twin: `ArenaDuelLayoutTest` (same cases).
struct ArenaDuelLayoutTests {
    private func sum(_ s: ArenaSplit) -> Int { s.message + s.backdrop + s.actions + s.hand + s.party }

    @Test func fold5InnerIsOneLargeColumn() {
        let l = ArenaDuelLayout.of(widthDp: 658, heightDp: 700, messageScale: 1.15, fontScale: 1.3, tight: false)
        #expect(l.large); #expect(l.columnWidth == 658)
        #expect(l.cardMaxWidth > ArenaDuelLayout.cardDefaultMaxDp && l.cardMaxHeight > 140)
        #expect(l.split.backdrop >= ArenaDuelLayout.backdropLargeMinDp)
        #expect(sum(l.split) == 700 - 3 * ArenaDuelLayout.gapDp)
    }
    @Test func narrowStaysTheSplit() {
        let l = ArenaDuelLayout.of(widthDp: 312, heightDp: 690, messageScale: 1.15, fontScale: 1.3, tight: false)
        #expect(!l.large)
        #expect(l.split == ArenaLayout.split(heightDp: 690 - 24, partySize: 1, fontScale: 1.15, tight: false)); #expect(l.cardMaxHeight == 140)
    }
    @Test func neverTwoColumnsAndAlwaysTheWholeHeight() {
        for w in [300, 344, 375, 412, 658, 829, 1200, 2000] { for h in [300, 330, 420, 600, 700, 900] {
            for fs in [1.0, 1.3] { for fill in [false, true] {
                let l = ArenaDuelLayout.of(widthDp: w, heightDp: h, messageScale: min(fs, 1.15), fontScale: fs, tight: h < 520, fillWidth: fill)
                #expect(l.columnWidth <= (fill ? w : ArenaDuelLayout.maxColumnDp) && l.columnWidth <= w)
                let plain = ArenaLayout.split(heightDp: h - 3 * ArenaDuelLayout.gapDp, partySize: 1, fontScale: min(fs, 1.15), tight: h < 520)
                #expect(l.split.party >= plain.party, "\(w)×\(h)@\(fs)")
                #expect(l.split.party >= ArenaLayout.gaugeDp)
                #expect(sum(l.split) == h - 3 * ArenaDuelLayout.gapDp, "\(w)×\(h)@\(fs)")
                #expect(l.split.hand >= ArenaDuelLayout.cardMinDp + 12, "\(w)×\(h) hand \(l.split.hand)")
            } }
        } }
    }
    @Test func aTabletFillsTheWidthAPhoneStaysCentred() {
        let tab = ArenaDuelLayout.of(widthDp: 1600, heightDp: 900, messageScale: 1, fontScale: 1, tight: false, fillWidth: true)
        #expect(tab.columnWidth == 1600); #expect(tab.cardMaxWidth > ArenaDuelLayout.cardMaxDp)
        #expect(sum(tab.split) == 900 - 24)
        let phone = ArenaDuelLayout.of(widthDp: 1600, heightDp: 900, messageScale: 1, fontScale: 1, tight: false)
        #expect(phone.columnWidth == ArenaDuelLayout.maxColumnDp); #expect(phone.cardMaxWidth <= ArenaDuelLayout.cardMaxDp)
    }
    @Test func tabletLandscapeGrowsWiderInOneColumn() {
        let l = ArenaDuelLayout.of(widthDp: 1232, heightDp: 700, messageScale: 1, fontScale: 1, tight: false, fillWidth: true)
        #expect(l.columnWidth == 1232); #expect(l.large); #expect(sum(l.split) == 700 - 24)
        #expect(l.cardMaxWidth > ArenaDuelLayout.cardMaxDp && l.cardMaxHeight > ArenaDuelLayout.cardTallMaxDp)
        #expect(4 * l.cardMaxWidth + 3 * ArenaDuelLayout.cardGapDp <= l.columnWidth)
        #expect(l.split.hand == l.cardMaxHeight + 12)
        let room = l.split.hand + l.split.backdrop
        #expect(Float(l.split.backdrop) >= (Float(room) * ArenaDuelLayout.tabletArenaShare).rounded() && l.split.backdrop >= ArenaDuelLayout.backdropLargeMinDp)
        #expect(Int((Float(l.cardMaxHeight) / ArenaDuelLayout.cardAspect).rounded()) == l.cardMaxWidth)
        #expect(l.split.party >= ArenaDuelLayout.largeMemberDp(fontScale: 1))
        let two = ArenaDuelLayout.of(widthDp: 1232, heightDp: 700, messageScale: 1, fontScale: 1, tight: false, partySize: 2, fillWidth: true)
        #expect(sum(two.split) == 700 - 24); #expect(two.columnWidth == 1232)
        #expect(two.cardMaxWidth == (ArenaDuelLayout.maxColumnDp - 3 * ArenaDuelLayout.cardGapDp) / 4)
    }
    @Test func tabletPortraitGrowsWiderInOneColumn() {
        let l = ArenaDuelLayout.of(widthDp: 768, heightDp: 1150, messageScale: 1, fontScale: 1, tight: false, fillWidth: true)
        #expect(l.columnWidth == 768); #expect(sum(l.split) == 1150 - 24)
        #expect(l.cardMaxWidth == (768 - 3 * ArenaDuelLayout.cardGapDp) / 4)
        #expect(l.cardMaxHeight == Int((Float(l.cardMaxWidth) * ArenaDuelLayout.cardAspect).rounded()))
        #expect(l.split.backdrop >= l.split.hand)
    }
    @Test func fillWidthChangesNothingAtOrUnderTheCap() {
        for w in [312, 344, 375, 412, 658, 720] { for h in [330, 600, 700, 900] { for fs in [1.0, 1.3] {
            #expect(ArenaDuelLayout.of(widthDp: w, heightDp: h, messageScale: min(fs, 1.15), fontScale: fs, tight: h < 520)
                    == ArenaDuelLayout.of(widthDp: w, heightDp: h, messageScale: min(fs, 1.15), fontScale: fs, tight: h < 520, fillWidth: true))
        } } }
    }
    @Test func landscapeArenaShrinksFirstThenCards() {
        let fold = ArenaDuelLayout.of(widthDp: 829, heightDp: 600, messageScale: 1.15, fontScale: 1.3, tight: false)
        #expect(sum(fold.split) == 600 - 24); #expect(fold.split.backdrop >= ArenaDuelLayout.backdropShortMinDp)
        let phone = ArenaDuelLayout.of(widthDp: 800, heightDp: 330, messageScale: 1, fontScale: 1, tight: true)
        #expect(phone.cardMaxHeight == ArenaDuelLayout.cardMinDp); #expect(phone.split.backdrop == 306 - 62 - 84 - 88)
        #expect(sum(phone.split) == 330 - 24)
        #expect(phone.split.party == ArenaLayout.split(heightDp: 330 - 24, partySize: 1, fontScale: 1, tight: true).party)
    }
    /// Exact vectors, worked through the Kotlin twin (`ArenaDuelLayout.of`), so both platforms size the duel alike.
    @Test func sameNumbersAsKotlin() {
        #expect(ArenaDuelLayout.of(widthDp: 658, heightDp: 700, messageScale: 1.15, fontScale: 1.3, tight: false)
                == ArenaDuelLayout(split: ArenaSplit(message: 71, backdrop: 256, actions: 0, hand: 188, party: 161), columnWidth: 658, cardMaxWidth: 140, cardMaxHeight: 176, large: true))
    }
}
