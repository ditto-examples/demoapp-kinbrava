import Foundation

/// One of the 16 PvP arenas (design `docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md`). Its backdrop is the
/// installed `background_arena_<id>.png` (art set `art/arenas`), drawn like a Raid room through `wing`. Presentation
/// only: no rules, no balance. Kotlin twin: `ArenaStage` in android/net `ArenaStage.kt` (same vectors).
public struct ArenaStage: Sendable, Hashable, Identifiable {
    public let id: String
    public let name: String

    public init(id: String, name: String) {
        self.id = id
        self.name = name
    }

    /// The background name the room backdrop loads (`background_<wing>.png`).
    public var wing: String { "arena_\(id)" }

    /// In the spec's order: the arena for a seed is `all[seed mod 16]`. Names as in `art/arenas/arenas.json`.
    public static let all: [ArenaStage] = [
        ArenaStage(id: "colosseum", name: "Roman Colosseum"),
        ArenaStage(id: "jungle_colosseum", name: "Jungle Colosseum"),
        ArenaStage(id: "frozen_lake", name: "Frozen Lake"),
        ArenaStage(id: "lava_bridge", name: "Lava Bridge"),
        ArenaStage(id: "storm_rooftop", name: "Storm Rooftop"),
        ArenaStage(id: "sunken_temple", name: "Sunken Temple"),
        ArenaStage(id: "desert_ruins", name: "Desert Ruins"),
        ArenaStage(id: "spider_nest", name: "Spider Nest"),
        ArenaStage(id: "haunted_graveyard", name: "Haunted Graveyard"),
        ArenaStage(id: "mushroom_grove", name: "Mushroom Grove"),
        ArenaStage(id: "clockwork_forge", name: "Clockwork Forge"),
        ArenaStage(id: "sky_bridge", name: "Sky Bridge"),
        ArenaStage(id: "dragons_hoard", name: "Dragon's Hoard"),
        ArenaStage(id: "volcano_crater", name: "Volcano Crater"),
        ArenaStage(id: "moonlit_shrine", name: "Moonlit Shrine"),
        ArenaStage(id: "pirate_deck", name: "Pirate Ship Deck"),
    ]

    /// The match's arena: both phones read the same `seed` from the match document. Any Int (0, negative) is valid
    /// (a floor modulo, as Kotlin's `Math.floorMod`).
    public static func forSeed(_ seed: Int) -> ArenaStage {
        let n = all.count
        return all[((seed % n) + n) % n]
    }

    /// The `RR_ARENA_STAGE=<id>` test switch: the arena with that id, or nil for nil or an unknown id.
    public static func forOverride(_ id: String?) -> ArenaStage? {
        guard let want = id?.trimmingCharacters(in: .whitespacesAndNewlines) else { return nil }
        return all.first { $0.id == want }
    }

    /// The arena to show: a known override wins, else the seed's.
    public static func pick(seed: Int, override: String?) -> ArenaStage {
        forOverride(override) ?? forSeed(seed)
    }
}

/// The Arena's match phases as the Message card sees them.
public enum ArenaMessagePhase: String, Sendable, Equatable {
    case lobby, waiting, connecting, countdown, live, won, lost, draw
}

/// The Arena's Message card lines (at most 2), Raid's Message card shared. The texts are today's Arena screen texts,
/// moved here so Android and iOS say the same thing. Players are named by hero name, never by slot. Kotlin twin:
/// `ArenaMessage` in android/net.
public enum ArenaMessage {
    /// `matchId`: waiting's "Match <id>". `openCount`: the lobby's "None yet…" only with no open match. `detail`: the
    /// result's second line (today's "You x/y HP · <name> x/y HP"). `selected`: live with a card picked shows
    /// "Now tap your opponent".
    public static func lines(phase: ArenaMessagePhase, stage: ArenaStage, countdownS: Int, opponentName: String?,
                             lastLine: String?, matchId: String? = nil, openCount: Int = 0, detail: String? = nil,
                             selected: Bool = false) -> [String] {
        let name = nonEmpty(opponentName)
        let second = nonEmpty(detail)
        let lines: [String] = switch phase {
        case .lobby: ["OPEN MATCHES NEARBY", openCount == 0 ? "None yet. Create one, or wait for someone nearby to." : nil].compactMap { $0 }
        case .waiting: [nonEmpty(matchId).map { "Match \($0)" }, "Waiting for an opponent to join…"].compactMap { $0 }
        case .connecting: ["Opponent: \(name ?? "…")", "Connecting peer to peer… (no host)"]
        // Whole seconds, at least 1, as today's countdown.
        case .countdown: ["\(stage.name) — \(max(1, countdownS))"]
        case .live: [nonEmpty(lastLine), selected ? "Now tap your opponent" : "Drag a card onto \(name ?? "your opponent")"].compactMap { $0 }
        case .won: ["VICTORY", second].compactMap { $0 }
        case .lost: ["DEFEAT", second].compactMap { $0 }
        case .draw: ["DRAW", second].compactMap { $0 }
        }
        return Array(lines.prefix(2))
    }

    private static func nonEmpty(_ s: String?) -> String? {
        guard let t = s?.trimmingCharacters(in: .whitespacesAndNewlines), !t.isEmpty else { return nil }
        return t
    }
}

/// The duel screen's heights, top to bottom, in pt/dp; they sum to the height given.
public struct ArenaSplit: Sendable, Equatable {
    public let message: Int
    public let backdrop: Int
    public let actions: Int
    public let hand: Int
    public let party: Int

    public init(message: Int, backdrop: Int, actions: Int, hand: Int, party: Int) {
        self.message = message
        self.backdrop = backdrop
        self.actions = actions
        self.hand = hand
        self.party = party
    }
}

/// The duel screen's vertical split (one column): Message card · arena backdrop (the opponent) · action bar (0 in
/// Stage 1) · hand · party (your card with the power gauge). Kotlin twin: `ArenaLayout` in android/net.
public enum ArenaLayout {
    /// The party card's power gauge, at least this tall (never smaller than today's power bar).
    public static let gaugeDp = 28
    /// The party area shows the arena art zoomed this much from the bottom centre…
    public static let zoom = 1.6
    /// …under a black overlay at this alpha.
    public static let shade = 0.45

    /// The smallest a party member's card gets: the gauge plus its name, portrait and HP.
    public static let memberMinDp = gaugeDp + 60
    /// A party member's card when there is room.
    public static let memberDp = 120
    /// The backdrop never goes below this while the party can still give way.
    public static let backdropMinDp = 120
    /// Today's Arena hand (`ArenaView.hand`): the tallest card (`PlayerLayout.cardMaxHeight`, 140, or 116 when tight)
    /// plus Android's 6 + 6 row padding (kept on both so the split is the same). The hint line moves into the Message card.
    public static let handDp = 140 + 12
    public static let handTightDp = 116 + 12

    /// `tight` is the screen's `PlayerLayout.tight` (the hand's shorter cards).
    public static func split(heightDp: Int, partySize: Int, fontScale: Double, tight: Bool) -> ArenaSplit {
        let members = max(1, partySize)
        // Rounded half up, as Kotlin's Math.round.
        let message = Int((Double(FightMessage.Layout.cardHeight) * fontScale + 0.5).rounded(.down))
        let hand = tight ? handTightDp : handDp
        let actions = 0
        let fixed = message + actions + hand
        let partyMin = members * memberMinDp
        var party = members * memberDp
        // The backdrop takes the rest; under its minimum, the party gives way first, down to its own minimum.
        if heightDp - fixed - party < backdropMinDp { party = max(partyMin, heightDp - fixed - backdropMinDp) }
        // Not even room for both minimums: the party (your gauge) keeps what is left and the backdrop shrinks.
        party = min(party, max(0, heightDp - fixed))
        let backdrop = max(0, heightDp - fixed - party)
        return ArenaSplit(message: message, backdrop: backdrop, actions: actions,
                          hand: heightDp - message - backdrop - actions - party, party: party)
    }
}

/// The LIVE Message card's first line: the newer of the last hit on me and my last cast result, by the client's feedback
/// order (`CastFeedback.seq`, set by `ArenaClient`). Pure, so a rebuilt screen (fold, rotation) picks the same one.
/// Kotlin twin: `ArenaFeedback` in android/net `ArenaStage.kt`.
public enum ArenaFeedback {
    /// `hit` wins a tie (as Kotlin: the result only when its `seq` is greater).
    public static func newest<F>(hit: F?, result: F?, seq: (F) -> Int) -> F? {
        guard let hit else { return result }
        guard let result else { return hit }
        return seq(result) > seq(hit) ? result : hit
    }
}

/// The duel's sizes for its whole area (`widthDp` × `heightDp`, pt): the split, the column's width, and how big the
/// hand's cards, the opponent card and your party card get. Kotlin twin: `ArenaDuelLayout` in android/net
/// `ArenaStage.kt` (same rules, same numbers, same tests).
///
/// - **Always one column** (user, 2026-11-22): Message · arena · action bar · hand · party, on every iPhone and iPad in
///   every orientation. Never two columns.
/// - **A tablet fills the width** (user, 2026-11-23, "grow wider"): when the window's smallest width is at least
///   `tabletSwDp` (`fillWidth`), the column is the whole area and each hand card takes its quarter of the row at
///   `cardAspect` while the arena keeps at least `tabletArenaShare` of the height they share. Below that the column is
///   at most `maxColumnDp` wide, centred.
/// - **A wide column uses the width** (`largeDp` and up): bigger cards (up to `cardMaxDp` × `cardTallMaxDp`), the large
///   opponent and party cards (the gauge `gaugeLargeDp`); the arena never under `backdropLargeMinDp`.
/// - **A short window (landscape) keeps the column usable:** the arena shrinks first, down to `backdropShortMinDp`; then
///   the cards shrink (not under `cardMinDp`); the party keeps its card and the 28 pt gauge.
public struct ArenaDuelLayout: Sendable, Equatable {
    public let split: ArenaSplit
    /// The column's width: the area's width, at most `maxColumnDp` unless it fills a tablet, centred.
    public let columnWidth: Int
    /// The hand's cards at their widest and tallest.
    public let cardMaxWidth: Int
    public let cardMaxHeight: Int
    /// Large opponent and party cards (a wide column).
    public let large: Bool

    public init(split: ArenaSplit, columnWidth: Int, cardMaxWidth: Int, cardMaxHeight: Int, large: Bool) {
        self.split = split; self.columnWidth = columnWidth; self.cardMaxWidth = cardMaxWidth
        self.cardMaxHeight = cardMaxHeight; self.large = large
    }

    public static let gapDp = 8
    public static let cardGapDp = 8
    /// Raid's widest card (`PlayingCard.maxWidth`).
    public static let cardDefaultMaxDp = 132
    public static let cardMaxDp = 140
    public static let cardAspect: Float = 1.4
    public static let cardTallMaxDp = 176
    public static let cardMinDp = 72
    public static let largeDp = 480
    public static let maxColumnDp = 720
    /// A window at least this wide in its smallest dimension is a tablet: the column fills it (`of`'s `fillWidth`).
    public static let tabletSwDp = 720
    /// On a tablet the arena keeps at least this share of the height it shares with the hand.
    public static let tabletArenaShare: Float = 0.45
    public static let gaugeLargeDp = 40
    public static let backdropLargeMinDp = 200
    public static let backdropShortMinDp = 80

    /// Kotlin's `Math.round` (half up).
    private static func round(_ x: Float) -> Int { Int((x + 0.5).rounded(.down)) }

    /// The large party card's height per member: padding, the gauge and three text lines that grow with `fontScale`.
    public static func largeMemberDp(fontScale: Double) -> Int { Int((86 + 58 * fontScale + 0.5).rounded(.down)) }

    /// `messageScale`: the Message card's text scale (capped lower than the rest); `fontScale`: the duel's;
    /// `partySize`: the cards in the party area (1 in a real 1v1; 2 in the 2v2 mock); `fillWidth`: the window is a tablet.
    public static func of(widthDp: Int, heightDp: Int, messageScale: Double, fontScale: Double, tight: Bool,
                          partySize: Int = 1, fillWidth: Bool = false) -> ArenaDuelLayout {
        let column = fillWidth ? widthDp : min(widthDp, maxColumnDp)
        let baseCardH = tight ? ArenaLayout.handTightDp - 12 : ArenaLayout.handDp - 12
        let usable = heightDp - 3 * gapDp
        let s = ArenaLayout.split(heightDp: usable, partySize: partySize, fontScale: messageScale, tight: tight)
        if column >= largeDp {
            let party = max(s.party, largeMemberDp(fontScale: fontScale) * max(1, partySize))
            if column > maxColumnDp {
                // A tablet: each card its quarter of the row at the card aspect, but the arena keeps its share of the
                // height it splits with the hand (and its large minimum): in landscape the height decides.
                var cardW = (column - 3 * cardGapDp) / 4
                var cardH = round(Float(cardW) * cardAspect)
                let room = usable - s.message - s.actions - party
                let handMax = room - max(backdropLargeMinDp, round(Float(room) * tabletArenaShare)) - 12
                if cardH > handMax { cardH = handMax; cardW = round(Float(cardH) / cardAspect) }
                if cardH >= baseCardH {
                    return ArenaDuelLayout(split: ArenaSplit(message: s.message, backdrop: room - (cardH + 12), actions: s.actions,
                                                             hand: cardH + 12, party: party),
                                           columnWidth: column, cardMaxWidth: cardW, cardMaxHeight: cardH, large: true)
                }
            }
            let cardW = legacyCardWidth(column, min(cardMaxDp, (column - 3 * cardGapDp) / 4))
            var cardH = max(baseCardH, min(cardTallMaxDp, round(Float(min(cardMaxDp, cardW)) * cardAspect)))
            // The arena keeps at least backdropLargeMinDp: the bigger hand gives way first, then the large sizes.
            var backdrop = usable - s.message - s.actions - (cardH + 12) - party
            if backdrop < backdropLargeMinDp { cardH = max(baseCardH, cardH - (backdropLargeMinDp - backdrop)) }
            backdrop = usable - s.message - s.actions - (cardH + 12) - party
            if backdrop >= backdropLargeMinDp {
                return ArenaDuelLayout(split: ArenaSplit(message: s.message, backdrop: backdrop, actions: s.actions, hand: cardH + 12, party: party),
                                       columnWidth: column, cardMaxWidth: cardW, cardMaxHeight: cardH, large: true)
            }
        }
        if s.backdrop >= backdropShortMinDp {
            return ArenaDuelLayout(split: s, columnWidth: column, cardMaxWidth: legacyCardWidth(column, cardDefaultMaxDp),
                                   cardMaxHeight: baseCardH, large: false)
        }
        // Short: the arena at its floor; the cards shrink to fit what is left (the party keeps the split's).
        let cardH = max(cardMinDp, min(baseCardH, usable - s.message - s.actions - s.party - backdropShortMinDp - 12))
        let backdrop = max(0, usable - s.message - s.actions - (cardH + 12) - s.party)
        return ArenaDuelLayout(split: ArenaSplit(message: s.message, backdrop: backdrop, actions: s.actions, hand: cardH + 12, party: s.party),
                               columnWidth: column, cardMaxWidth: legacyCardWidth(column, cardDefaultMaxDp), cardMaxHeight: cardH, large: false)
    }

    /// A card's width outside the tablet branch: as given, except on a tablet's full-width column, where the cards get
    /// exactly what a quarter of the `maxColumnDp` column gave them (so a tablet that can't fit the large hand, 2v2 in
    /// landscape, looks as it did).
    private static func legacyCardWidth(_ column: Int, _ width: Int) -> Int {
        column > maxColumnDp ? (maxColumnDp - 3 * cardGapDp) / 4 : width
    }
}
