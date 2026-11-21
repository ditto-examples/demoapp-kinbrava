import SwiftUI

/// The room results screen as the host and the phones draw it (docs/superpowers/specs/2026-11-20-room-results-design.md):
/// the host's RoomResults with each seat's name and portrait. The host builds it from its rules, a phone from the
/// RoomResults message and the latest State. Android's twins are `RoomResultsBoard.kt` (android/net) and `RoomResultsScreen` in `MainActivity.kt`.
public struct RoomResultsBoard: Equatable, Sendable {
    public struct Row: Equatable, Sendable, Identifiable {
        public var id: Int { slot }
        public let slot: Int
        public var name: String
        public var portraitID: Int
        public var classID: String
        public var bot: Bool
        public let room: RaidHeroStats
        public let run: RaidHeroStats
        public let continued: Bool
        public let away: Bool

        public init(slot: Int, name: String, portraitID: Int, classID: String, bot: Bool, room: RaidHeroStats, run: RaidHeroStats,
                    continued: Bool, away: Bool) {
            self.slot = slot; self.name = name; self.portraitID = portraitID; self.classID = classID; self.bot = bot
            self.room = room; self.run = run; self.continued = continued; self.away = away
        }
    }

    public let roomIndex: Int
    public let kind: RaidRoomKind
    /// "Fungal Cavern".
    public let wingName: String
    public let roomCount: Int
    public let roomPoints: Int
    public let score: Int
    public let roomMs: Int
    public let runMs: Int
    public let combos: Int
    public let runCombos: Int
    /// One per seated hero, in slot order.
    public var rows: [Row]
    public let ready: Int
    public let needed: Int
    /// Ms before the timeout moves the table on, when `receivedAt` (0 for the boss room's).
    public let msLeft: Int
    /// The boss room: the raid is won; the table shows the whole run's totals and leads into VICTORY.
    public let lastRoom: Bool
    public let receivedAt: Date

    public init(roomIndex: Int, kind: RaidRoomKind, wingName: String, roomCount: Int, roomPoints: Int, score: Int, roomMs: Int, runMs: Int,
                combos: Int, runCombos: Int, rows: [Row], ready: Int, needed: Int, msLeft: Int, lastRoom: Bool, receivedAt: Date = Date()) {
        self.roomIndex = roomIndex; self.kind = kind; self.wingName = wingName; self.roomCount = roomCount
        self.roomPoints = roomPoints; self.score = score; self.roomMs = roomMs; self.runMs = runMs
        self.combos = combos; self.runCombos = runCombos; self.rows = rows; self.ready = ready; self.needed = needed
        self.msLeft = msLeft; self.lastRoom = lastRoom; self.receivedAt = receivedAt
    }

    /// The numbers the table shows: this room's, or the whole run's after the boss.
    public func stats(_ row: Row) -> RaidHeroStats { lastRoom ? row.run : row.room }

    /// Whole seconds before the timeout at `date` (counted down locally from `msLeft`).
    public func secondsLeft(at date: Date = Date()) -> Int {
        let elapsed = Int(max(0, date.timeIntervalSince(receivedAt)) * 1000)
        return (max(0, msLeft - elapsed) + 999) / 1000
    }

    /// "ROOM 2 CLEAR · Fungal Cavern" (" · ELITE" for an elite or treasure room); the boss room: "BOSS CLEAR · …".
    public var title: String {
        let kindTag = kind == .elite || kind == .treasure ? " · \(kind.rawValue.uppercased())" : ""
        return (lastRoom || kind == .boss ? "BOSS CLEAR" : "ROOM \(roomIndex + 1) CLEAR") + " · \(wingName)" + kindTag
    }
}

/// How a screen offers CONTINUE.
enum ContinueOffer: Equatable {
    /// The phone can continue.
    case live
    /// This phone continued: "Waiting for others… 2/4" (button off).
    case waiting
    /// The host's CONTINUE: moves everyone on.
    case host
    /// Nothing to continue (the boss room's results).
    case none
}

/// The results table: title, points and score, one row per hero (DAMAGE, HEALING, SAVES; ★ on the top of each
/// column), room time and combos, readiness and the seconds left, and CONTINUE. `mySlot` (a phone) highlights
/// its own row and adds its rank per column. `scale` 1 on a phone; the host draws it bigger.
struct RoomResultsPanel<Footer: View>: View {
    let board: RoomResultsBoard
    var mySlot: Int? = nil
    var compact = false
    var scale: CGFloat = 1
    /// The host's wide table (roomier columns); phones keep the hero names readable on a 360-point screen.
    var host = false
    let offer: ContinueOffer
    var onContinue: () -> Void = {}
    /// Where the CONTINUE button is (global), for the bot's finger.
    var onContinueFrame: (CGRect) -> Void = { _ in }
    @ViewBuilder var footer: () -> Footer

    private var damage: [Int] { board.rows.map { board.stats($0).damage } }
    private var healing: [Int] { board.rows.map { board.stats($0).healing } }
    private var saves: [Int] { board.rows.map { board.stats($0).saves } }
    private var statWidth: CGFloat { host ? 72 * scale : (compact ? 50 : 56) }
    private var readyWidth: CGFloat { host ? 44 * scale : (compact ? 22 : 26) }
    private func size(_ s: CGFloat) -> CGFloat { s * scale }

    var body: some View {
        VStack(spacing: compact ? 6 : 10 * scale) {
            header
            table
            summary
            if let mySlot, let i = board.rows.firstIndex(where: { $0.slot == mySlot }) { ranks(i) }
            continueArea
            footer()
        }
        .padding(compact ? 10 : 16 * scale)
        .frame(maxWidth: .infinity)
        .background(Palette.panel.opacity(0.94), in: RoundedRectangle(cornerRadius: 12 * scale))
        .overlay(RoundedRectangle(cornerRadius: 12 * scale).stroke(Palette.gold.opacity(0.7), lineWidth: 2))
    }

    @ViewBuilder
    private var header: some View {
        if board.lastRoom {
            HStack(spacing: size(10)) {
                PixelCrown().frame(width: size(compact ? 30 : 44), height: size(compact ? 30 : 44))
                Text("VICTORY").font(.px(size: size(compact ? 28 : 40), .heavy)).foregroundStyle(Palette.gold)
            }
        }
        Text(board.title.uppercased())
            .font(.px(size: size(compact ? 15 : 19), .bold)).foregroundStyle(board.lastRoom ? Palette.text : Palette.gold)
            .lineLimit(1).minimumScaleFactor(0.6)
        Text(board.lastRoom
             ? "+\(NumberText.grouped(board.roomPoints)) BOSS ROOM · FINAL SCORE \(NumberText.grouped(board.score))"
             : "+\(NumberText.grouped(board.roomPoints)) POINTS · SCORE \(NumberText.grouped(board.score))")
            .font(.px(size: size(compact ? 13 : 15), .bold)).foregroundStyle(Palette.text)
            .lineLimit(1).minimumScaleFactor(0.6)
        if board.lastRoom {
            Text("WHOLE RUN").font(.px(size: size(12), .bold)).foregroundStyle(Palette.muted)
        }
    }

    private var table: some View {
        VStack(spacing: compact ? 3 : 5 * scale) {
            HStack(spacing: size(6)) {
                Text("HERO").frame(maxWidth: .infinity, alignment: .leading)
                Text("DAMAGE").frame(width: statWidth, alignment: .trailing)
                Text("HEALING").frame(width: statWidth, alignment: .trailing)
                Text("SAVES").frame(width: statWidth * 0.8, alignment: .trailing)
                if !board.lastRoom { Color.clear.frame(width: readyWidth, height: 1) }
            }
            .font(.px(size: size(compact ? 10 : 12), .bold)).foregroundStyle(Palette.muted)
            .lineLimit(1).minimumScaleFactor(0.6)
            let dStars = ResultsRanking.stars(damage), hStars = ResultsRanking.stars(healing), sStars = ResultsRanking.stars(saves)
            ForEach(Array(board.rows.enumerated()), id: \.element.id) { i, row in
                let mine = row.slot == mySlot
                let color = Palette.slots[row.slot % Palette.slots.count]
                HStack(spacing: size(6)) {
                    HStack(spacing: size(6)) {
                        PortraitBadge(id: row.portraitID, size: host ? size(30) : (compact ? 22 : 26))
                        Text(row.name.isEmpty ? "P\(row.slot + 1)" : row.name)
                            .font(.px(size: size(compact ? 13 : 15), .bold)).foregroundStyle(color)
                            .lineLimit(1).minimumScaleFactor(0.6)
                        if row.bot && host { // phones: the name gets the room (the host shows the BOT tag)
                            Text("BOT").font(.px(size: size(9), .bold)).foregroundStyle(Palette.muted)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    stat(board.stats(row).damage, star: dStars[i]).frame(width: statWidth, alignment: .trailing)
                    stat(board.stats(row).healing, star: hStars[i]).frame(width: statWidth, alignment: .trailing)
                    stat(board.stats(row).saves, star: sStars[i]).frame(width: statWidth * 0.8, alignment: .trailing)
                    if !board.lastRoom { readyMark(row).frame(width: readyWidth, alignment: .trailing) }
                }
                .padding(.horizontal, size(6)).padding(.vertical, compact ? 2 : 4 * scale)
                .background(mine ? color.opacity(0.18) : Color.black.opacity(0.18), in: RoundedRectangle(cornerRadius: 6))
                .overlay { if mine { RoundedRectangle(cornerRadius: 6).stroke(color, lineWidth: 1.5) } }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(mine ? "You, " : "")\(row.name)\(row.bot ? ", bot" : ""): \(board.stats(row).damage) damage, \(board.stats(row).healing) healing, \(board.stats(row).saves) saves")
            }
        }
    }

    private func stat(_ value: Int, star: Bool) -> some View {
        HStack(spacing: size(2)) {
            if star { Image(systemName: "star.fill").font(.system(size: size(compact ? 9 : 11))).foregroundStyle(Palette.gold) }
            Text(NumberText.grouped(value)).font(.px(size: host ? size(16) : (compact ? 12 : 14), .bold))
                .foregroundStyle(star ? Palette.gold : Palette.text).lineLimit(1).minimumScaleFactor(0.6)
        }
    }

    @ViewBuilder
    private func readyMark(_ row: RoomResultsBoard.Row) -> some View {
        if row.away {
            Text("AWAY").font(.px(size: size(9), .bold)).foregroundStyle(Palette.muted)
        } else if row.continued {
            Image(systemName: "checkmark").font(.system(size: size(compact ? 11 : 14), weight: .heavy)).foregroundStyle(Palette.ok)
                .accessibilityLabel("Ready")
        } else {
            Text("…").font(.px(size: size(13), .bold)).foregroundStyle(Palette.muted)
        }
    }

    private var summary: some View {
        let time = TelegraphText.clock(board.lastRoom ? board.runMs : board.roomMs)
        let combos = board.lastRoom ? board.runCombos : board.combos
        return Text("\(board.lastRoom ? "RUN TIME" : "ROOM TIME") \(time) · COMBOS \(NumberText.grouped(combos))")
            .font(.px(size: size(compact ? 12 : 14), .bold)).foregroundStyle(Palette.muted)
            .lineLimit(1).minimumScaleFactor(0.6)
    }

    /// "#1 DAMAGE · #2 HEALING" for this phone's hero: only real ranks; nothing done, no line.
    @ViewBuilder
    private func ranks(_ i: Int) -> some View {
        if let line = ResultsRanking.rankLine(damage: damage, healing: healing, saves: saves, index: i) {
            Text(line)
                .font(.px(size: size(compact ? 13 : 15), .bold)).foregroundStyle(Palette.gold)
                .lineLimit(1).minimumScaleFactor(0.6)
        }
    }

    @ViewBuilder
    private var continueArea: some View {
        if offer != .none {
            TimelineView(.periodic(from: .now, by: 0.25)) { context in
                Text("\(board.ready)/\(board.needed) READY · \(board.secondsLeft(at: context.date)) s")
                    .font(.px(size: size(compact ? 13 : 16), .bold)).foregroundStyle(Palette.text)
                    .accessibilityLabel("\(board.ready) of \(board.needed) ready, \(board.secondsLeft(at: context.date)) seconds left")
            }
            Group {
                switch offer {
                case .waiting:
                    PixelButton("WAITING FOR OTHERS… \(board.ready)/\(board.needed)", compact: compact) {}
                        .disabled(true)
                case .host:
                    PixelButton("CONTINUE", icon: "forward.fill", action: onContinue)
                        .frame(maxWidth: size(360))
                        .accessibilityHint("Starts the next room for everyone")
                default:
                    PixelButton("CONTINUE", icon: "forward.fill", compact: compact, action: onContinue)
                }
            }
            .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { onContinueFrame($0) }
            if offer == .host {
                Text("Moves everyone on").font(.px(size: size(11))).foregroundStyle(Palette.muted)
            }
        }
    }
}
