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
