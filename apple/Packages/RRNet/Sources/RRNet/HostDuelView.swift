import SwiftUI

// The host's booth view of a PvP Tournament match (phase 5, plan Decision 8): the booth's main display shows the match
// big while it counts down, plays, and shows its result until NEXT MATCH (the final's until NEW TOURNAMENT). Plan
// 2026-12-04 Task 11: drawn by the SpriteKit `BoothDuelScene` with the shared module's hit effects. Presentation only: the match comes from `TourneyMatchCore.feed` (through
// `TournamentHost.booth`), every word from the shared C++ rules (`HostText.startingIn` / `boothWins` / `winsByForfeit` / `replayLine`, the
// hit lines from `Watch.hitLine` through `TournamentHost.watchLine`), heroes named by hero name. The art and look are the
// Arena's (`ArenaArtView`, portraits, `Palette`, the `.px` fonts, the Arena's status words).

/// The match the booth view shows: the engine's feed, every seat (side A first: slot 0 in 1v1, slots 0–1 in 2v2) and the
/// arena from the match's seed.
public struct TourneyBooth: Equatable {
    public var feed: TourneyWatchFeed
    public var seats: [TourneyMatchSeat]
    public var stage: ArenaStage

    public init(feed: TourneyWatchFeed, seats: [TourneyMatchSeat], stage: ArenaStage) {
        self.feed = feed; self.seats = seats; self.stage = stage
    }
}

/// The live match on the booth (plan 2026-12-04 Task 6, owner-approved mockup `live-match.html`):
/// - the arena stage on top (about a third of the height): the arena's art in the brown frame, its name and the round
///   (the ladder's round title), both sides' names ("Vex & Mara" against "Skyler & Brin", the shared `against`) and the
///   banner (the countdown's "Starting in {n}", the clock while live, "{name} wins!" / "{team} win" or the replay line);
/// - the two sides side by side, one framed card per fighter (`BoothDuelScene`: portrait, name, class, status words,
///   current ping, HP bar, 60 s ping graph), the team's name over its cards in 2v2, the winner's cards ringed gold;
/// - the last 3 hit lines, newest first;
/// - the watcher strip: "WATCHING (n of cap)" (shared `watchingStrip`) and a `WatcherChip` per phone watching.
/// Text is about 40 % smaller than the phase 5 booth's. The graphs and readings move on a 1 s tick (`BoothPing`). Task 11: the
/// hit effects fly between the cards' portraits (`fxHits`).
struct HostDuelView: View {
    let feed: TourneyWatchFeed
    let seats: [TourneyMatchSeat]
    let stage: ArenaStage
    let catalog: RaidCatalog?
    /// One hit as its neutral line (shared `Watch.hitLine`, hero names).
    let line: (TourneyWatchHit) -> String
    let text: TourneyHostText
    /// Phase 7: a side's name, "Vex & Mara" (shared `TeamName.of`, hero names).
    var teamName: (Int) -> String = { _ in "" }
    /// The booth's scale (`HostTournamentBoardView`): 1 for a 700-point column.
    var scale: CGFloat = 1
    /// The height to fill (the booth's display less its padding); nil: as tall as the content.
    var height: CGFloat?
    /// The display's width less its padding: the stage is about a third of the height, but never taller than 42 % of
    /// the width (a portrait iPad would otherwise get a very tall stage).
    var width: CGFloat?
    /// The ladder's round title of this match ("ROUND 1", "FINAL"); nil when the ladder can't be read.
    var roundTitle: String?
    /// The booth's ping samples and link states; nil draws empty graphs.
    var ping: BoothPing?
    /// The phones watching now, as rows of the frozen bracket (hero name, portrait), read on each 1 s tick (so a watcher
    /// swapped for another, the count unchanged, shows), and the watch cap in force.
    var watchers: () -> [TourneyHostRow] = { [] }
    var watchCap = 0

    /// Task 11: the host's own hits, poison ticks and assists of the match (`TourneyMatchCore.fxHits`, newest last, at most
    /// 32), for the hit effects; read by the scene on each refresh.
    var fxHits: () -> [TourneyWatchHit] = { [] }

    /// The hit lines shown (newest first).
    static let hitLines = BoothDuelScene.hitLines

    /// Plan 2026-12-04 Task 11: the booth's live match is SpriteKit (`BoothDuelScene`, with the shared module's hit
    /// effects); this view only hands it the values, as tall as `height` (or the content's own height).
    var body: some View {
        let input = sceneInput
        // Task 11 fix 1: the view reaches into the board's side padding (the content stays where it was, `gutter` in), so a
        // pop on an edge card's portrait is drawn whole instead of cut at the view's edge.
        BoothDuelView(input: input)
            .frame(maxWidth: .infinity)
            .frame(height: height ?? BoothDuelScene.naturalHeight(input))
            .padding(.horizontal, -input.gutter)
    }

    /// The board's side padding at this scale (`HostTournamentBoardView.padH`).
    private var gutter: CGFloat { HostTournamentBoardView.padH * scale }

    private var sceneInput: BoothDuelScene.Input {
        let ping = ping
        return BoothDuelScene.Input(feed: feed, seats: seats, stage: stage, catalog: catalog, line: line, text: text, teamName: teamName,
                                    scale: scale, height: height, width: width, roundTitle: roundTitle,
                                    track: { ping?.track(player: $0) }, nowMs: { ping?.nowMs ?? 0 }, watchers: watchers,
                                    watchCap: watchCap, fxHits: fxHits, gutter: gutter)
    }
}
