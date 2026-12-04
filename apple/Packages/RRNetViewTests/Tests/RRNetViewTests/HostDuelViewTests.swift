#if os(macOS)
import AppKit
import RRFormat
import SwiftUI
import Testing
@testable import RRNet

/// The booth's 2v2 view (phase 7 Task 4, fix round 1): the two teams are framed groups with their names and AGAINST
/// between them. Laid out headless on the Mac at a wide (row) and a narrow (stacked) width: the narrow layout is the
/// taller one (the groups stack: team A, AGAINST, team B). `RR_VIEWTEST_SHOTS=<dir>` also writes PNGs of both, the
/// review's look at the narrow window the iPad simulator can't make.
@MainActor
struct HostDuelViewTests {
    private let text = TourneyHostText(modeRaid: "x", modeTournament: "x", format: "x", oneVOne: "x", twoVTwo: "x", open: "x", opening: "x", entrants: "x", bot: "x", remove: "x", removeMessage: "x", removeConfirm: "x", removeKeep: "x", cancel: "x", cancelTitle: "x", cancelMessage: "x", cancelConfirm: "x", cancelKeep: "x", cancelling: "x", cancelFailed: "x", idleTitle: "x", idleLine: "x", raidPaused: "x", openFailed: "x", openNoSync: "x", raidStarting: "x", start: "x", startTitle: "x", startMessage: "x", startConfirm: "x", startKeep: "x", starting: "x", startFailed: "x", startLocked: "x", notFullAnyMore: "x", ladder: "x", champion: "x", championTbd: "x", cancelRunningMessage: "x", newTournament: "x", nextMatch: "x", startMatch: "x", startingIn: "Starting in {n}", boothWins: "{name} wins!", replayLine: "x", forfeitConfirm: "x", forfeitKeep: "x", restart: "x", restartTitle: "x", restartMessage: "x", restartConfirm: "x", restartKeep: "x", saving: "x", stillSaving: "x", winsByForfeit: "x", changeResult: "x", changeConfirm: "x", changeKeep: "x", resumeTitle: "x", resume: "x", resuming: "x", won: "x", against: "against", teamWins: "{team} win", teamWinsByForfeit: "{team} win by forfeit")
    private let seats = [
        TourneyMatchSeat(slot: 0, playerId: "a", name: "Vex", heroClass: "warrior", portraitId: 1, bot: false, team: 0),
        TourneyMatchSeat(slot: 1, playerId: "b", name: "Gorin", heroClass: "cleric", portraitId: 2, bot: false, team: 0),
        TourneyMatchSeat(slot: 2, playerId: "c", name: "Mara", heroClass: "mage", portraitId: 3, bot: false, team: 1),
        TourneyMatchSeat(slot: 3, playerId: "d", name: "Ash", heroClass: "rogue", portraitId: 4, bot: false, team: 1),
    ]
    private var feed: TourneyWatchFeed {
        let hero = { (hp: Int, max: Int) in
            TourneyHeroSnapshot(hp: hp, maxHp: max, powerMilli: 0, hand: [], weakness: "fire", glowing: false, knockedOut: hp == 0)
        }
        return TourneyWatchFeed(matchID: "r1m0", phase: .live, msLeft: 125_000,
                                heroes: [0: hero(400, 540), 1: hero(0, 300), 2: hero(200, 270), 3: hero(250, 280)],
                                hits: [TourneyWatchHit(seq: 2, assist: TourneyWatchAssist(caster: 1, target: 0, card: 1, healed: 30,
                                                                                         power: 0, revived: false, shielded: false, guarded: false))])
    }

    private func view() -> some View {
        HostDuelView(feed: feed, seats: seats, stage: ArenaStage.forSeed(1), catalog: nil, line: { _ in "Gorin heals Vex" },
                     text: text, teamName: { $0 == 0 ? "Vex & Gorin" : "Mara & Ash" }, scale: 1)
            .padding(16).background(Color.black)
    }

    /// Hosts the view at `width` and lets `onGeometryChange` settle (the wide/narrow choice is made from the measured width).
    private func host(width: CGFloat) -> NSHostingView<AnyView> {
        let h = NSHostingView(rootView: AnyView(view()))
        h.frame = CGRect(x: 0, y: 0, width: width, height: 2000)
        for _ in 0..<5 {
            h.layoutSubtreeIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.05))
        }
        let fit = h.fittingSize.height
        h.frame = CGRect(x: 0, y: 0, width: width, height: fit)
        h.layoutSubtreeIfNeeded()
        return h
    }

    @Test func narrowStacksTheTeamsWideShowsThemInARow() throws {
        let wide = host(width: 900)
        let narrow = host(width: 420)
        // Stacked, the two groups (and AGAINST) are one above the other: far taller than the row.
        #expect(narrow.fittingSize.height > wide.fittingSize.height * 1.4,
                "narrow \(narrow.fittingSize.height) wide \(wide.fittingSize.height)")
        guard let dir = ProcessInfo.processInfo.environment["RR_VIEWTEST_SHOTS"] else { return }
        for (name, h) in [("wide", wide), ("narrow", narrow)] {
            guard let rep = h.bitmapImageRepForCachingDisplay(in: h.bounds) else { continue }
            h.cacheDisplay(in: h.bounds, to: rep)
            if let png = rep.representation(using: .png, properties: [:]) {
                try png.write(to: URL(fileURLWithPath: dir).appendingPathComponent("t4f1-booth-\(name)-headless.png"))
            }
        }
    }
}
#endif
