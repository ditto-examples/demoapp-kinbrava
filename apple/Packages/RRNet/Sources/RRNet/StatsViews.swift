import CoreImage
import CoreImage.CIFilterBuiltins
import RRFormat
import SwiftUI

// Event stats screens (spec project 2): the prize code card on the phones' results, MY CODES, and the LEADERBOARD
// (phones and host). The host's CLAIM screen is in ClaimViews.swift. Twins of Android's StatsScreens.kt.

// MARK: QR

/// A claim code as a QR code (CoreImage), drawn with hard pixels on white with a quiet zone, so a camera reads it
/// off a phone screen.
struct ClaimQR: View {
    let code: String
    var size: CGFloat = 180

    private static let cache = NSCache<NSString, CGImage>()

    static func image(_ code: String) -> CGImage? {
        if let cg = cache.object(forKey: code as NSString) { return cg }
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(code.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let cg = CIContext(options: [.useSoftwareRenderer: false]).createCGImage(output, from: output.extent)
        if let cg { cache.setObject(cg, forKey: code as NSString) }
        return cg
    }

    var body: some View {
        Group {
            if let cg = Self.image(code) {
                Image(decorative: cg, scale: 1).resizable().interpolation(.none).scaledToFit()
            } else {
                Text(code).font(.px(.caption)).foregroundStyle(.black)
            }
        }
        .padding(size * 0.08)
        .frame(width: size, height: size)
        .background(Color.white, in: RoundedRectangle(cornerRadius: 6))
        .accessibilityLabel("QR code for prize code \(code)")
    }
}

// MARK: Code status (shared PhoneCodes)

/// Works out (off the main thread) the hash of one of this phone's codes, then follows its status in the synced
/// records: shown only once a record holds the hash (registered).
@MainActor
@Observable
final class CodeWatch {
    private(set) var hash: String?
    func load(_ code: String) async {
        if let h = ClaimHashes.shared.get(code) { hash = h; return }
        hash = await ClaimHashes.shared.hash(code)
    }

    static func status(_ claim: LocalClaim, hash: String?, _ status: DittoStatus) -> StatsCodeStatus {
        let data = status.statsData // read first, so the view follows every sync even before the rules are set
        guard let hash, let rules = status.statsRules else { return .unknown }
        return rules.codeStatus(recordID: claim.recordId, codeHash: hash, data)
    }
}

/// The phone's prize code at the end of a run or Arena match: QR + text code and "SAVE THIS CODE TO CLAIM A PRIZE",
/// once a synced record holds its hash. Until then (the host's record hasn't reached the phone yet) it says so and
/// shows no code: a code no record holds can't be claimed. Bots never get one (`claim` is nil).
struct ClaimCodeCard: View {
    let claim: LocalClaim
    let status: DittoStatus
    var compact = false
    @State private var watch = CodeWatch()

    var body: some View {
        let s = CodeWatch.status(claim, hash: watch.hash, status)
        VStack(spacing: 8) {
            if s.registered {
                Text("SAVE THIS CODE TO CLAIM A PRIZE").font(.px(size: compact ? 14 : 17, .heavy)).foregroundStyle(Palette.gold)
                    .multilineTextAlignment(.center)
                ClaimQR(code: claim.code, size: compact ? 132 : 176)
                // Codes in a monospaced font: in Pixelify 2/8, 5/S and B/8 look alike (the check character would catch it,
                // but a clear code saves the retyping).
                Text(claim.code).font(.system(size: compact ? 20 : 26, weight: .bold, design: .monospaced)).foregroundStyle(Palette.text)
                    .textSelection(.enabled).lineLimit(1).minimumScaleFactor(0.6)
                    .accessibilityLabel("Prize code \(claim.code.map(String.init).joined(separator: " "))")
                Text("Take a screenshot. Whoever shows this code at a host claims the prize.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
                if !s.ranked {
                    Text("Bots played, so this one isn't on the leaderboard.").font(.px(.caption2, .bold)).foregroundStyle(Palette.warn)
                        .multilineTextAlignment(.center)
                }
                if s.claim != .unclaimed, let hit = s.hit {
                    Text(StatsText.claim(s.claim, hit.claims)).font(.px(.caption, .bold)).foregroundStyle(Palette.ok)
                        .multilineTextAlignment(.center)
                }
            } else {
                Text("SAVING YOUR PRIZE CODE…").font(.px(size: compact ? 13 : 15, .heavy)).foregroundStyle(Palette.muted)
                Text(claim.kind == Stats.RecordKind.arena.rawValue
                     ? "It shows here once this match's record is saved."
                     : "It shows here once the host's record of this run reaches your phone.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted).multilineTextAlignment(.center)
            }
        }
        .padding(12)
        .frame(maxWidth: 420)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.gold.opacity(s.registered ? 0.8 : 0.3), lineWidth: 2))
        .task(id: claim.code) { await watch.load(claim.code) }
    }
}

// MARK: MY CODES

/// This phone's past prize codes (System Configuration → MY CODES), newest first: when, what, the character and the
/// score, and the code + QR for each one a record holds. Only the selected hero's codes show (`heroId`; none when no hero
/// is selected), so a shared booth phone never hands one player's code to the next. CLEAR PLAYERS FROM DEVICE empties the list.
struct MyCodesView: View {
    let status: DittoStatus
    let heroId: String?
    var back: BackPlace = .menu
    let onClose: () -> Void
    @State private var entries: [LocalClaim]
    @State private var open: String?

    init(status: DittoStatus, heroId: String?, back: BackPlace = .menu, onClose: @escaping () -> Void) {
        self.status = status; self.heroId = heroId; self.back = back; self.onClose = onClose
        _entries = State(initialValue: Array(ClaimCodeHistory.forHero(ClaimCodeHistory.entries(), heroId).reversed()))
    }

    var body: some View {
        StatsScreen(title: "MY CODES", back: back, onClose: onClose) {
            Text("Your hero's prize codes from past runs and Arena matches on this device. Show one to a host to claim a prize.")
                .font(.px(.caption2)).foregroundStyle(Palette.muted)
            if entries.isEmpty {
                Text("No codes yet. Finish a run or an Arena match to get one.").font(.px(.callout)).foregroundStyle(Palette.muted)
                    .padding(.vertical, 20)
            }
            ForEach(entries, id: \.code) { e in
                MyCodeRow(claim: e, status: status, open: open == e.code) { open = open == e.code ? nil : e.code }
            }
        }
    }
}

private struct MyCodeRow: View {
    let claim: LocalClaim
    let status: DittoStatus
    let open: Bool
    let toggle: () -> Void
    @State private var watch = CodeWatch()

    var body: some View {
        let s = CodeWatch.status(claim, hash: watch.hash, status)
        let arena = claim.kind == Stats.RecordKind.arena.rawValue
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline) {
                Text(arena ? "ARENA" : "RAID").font(.px(.caption, .heavy)).foregroundStyle(Palette.gold)
                Text(StatsText.when(s.hit?.playedAtMs ?? claim.atMs)).font(.px(.caption)).foregroundStyle(Palette.muted)
                Spacer()
                if let o = claim.outcome ?? s.hit?.outcome { Text(StatsText.outcome(o)).font(.px(.caption, .bold)).foregroundStyle(Palette.text) }
            }
            Text(line(s)).font(.px(.callout, .bold)).foregroundStyle(Palette.text).lineLimit(2).minimumScaleFactor(0.7)
            if s.registered {
                HStack {
                    Text(claim.code).font(.system(size: 18, weight: .bold, design: .monospaced)).foregroundStyle(Palette.gold).textSelection(.enabled)
                    Spacer()
                    if s.claim != .unclaimed { Text(s.claim == .claimedTwice ? "CLAIMED TWICE" : "CLAIMED").font(.px(.caption, .heavy)).foregroundStyle(Palette.ok) }
                    PixelButton(open ? "HIDE QR" : "QR", icon: "qrcode", compact: true, action: toggle)
                }
                if open { ClaimQR(code: claim.code, size: 200).frame(maxWidth: .infinity) }
                if !s.ranked { Text("Bots played: not on the leaderboard.").font(.px(.caption2)).foregroundStyle(Palette.warn) }
            } else {
                Text(watch.hash == nil ? "Checking…" : "No saved record holds this code yet, so it can't be claimed.")
                    .font(.px(.caption2)).foregroundStyle(Palette.muted)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .task(id: claim.code) { await watch.load(claim.code) }
    }

    /// "Mira · Normal · score 1,234" / "Mira vs Bran · 120 dmg".
    private func line(_ s: StatsCodeStatus) -> String {
        var parts = [claim.characterName.isEmpty ? "?" : claim.characterName]
        if claim.kind == Stats.RecordKind.arena.rawValue {
            if let o = claim.opponentName ?? s.hit?.opponentName, !o.isEmpty { parts[0] += " vs \(o)" }
            if let d = claim.damage { parts.append("\(NumberText.grouped(d)) damage") }
        } else {
            if let d = s.hit?.difficulty, !d.isEmpty { parts.append(StatsText.difficultyWord(d)) }
            if let score = claim.score ?? s.hit?.score { parts.append("score \(NumberText.grouped(score))") }
            if let t = claim.tableLabel, !t.isEmpty { parts.append(t) }
        }
        return parts.joined(separator: " · ")
    }
}

// MARK: LEADERBOARD

/// The event leaderboard (host big screen and phones, read-only): top teams per difficulty, top damage, top healing
/// and the Arena most wins; for the current event or all time; live as records sync. Bot runs and matches never show.
struct LeaderboardView: View {
    let status: DittoStatus
    /// The device's current event (nil: all time only).
    let event: String?
    var host = false
    var back: BackPlace = .menu
    let onClose: () -> Void
    @State private var allTime = false
    private let top = 10

    var body: some View {
        let filter = allTime ? nil : event
        let data = status.statsData // read first, so the view follows every sync even before the rules are set
        let boards = status.statsRules?.boards(data, event: filter) ?? StatsBoards()
        StatsScreen(title: "LEADERBOARD", wide: host, back: back, onClose: onClose) {
            if let event {
                HStack(spacing: 8) {
                    ConfigPick(selected: !allTime, title: event.uppercased(), hint: "this event") { allTime = false }
                    ConfigPick(selected: allTime, title: "ALL TIME", hint: "every record") { allTime = true }
                }
            } else {
                Text("ALL TIME · no event set (System Configuration → EVENT)").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
            }
            Text("Bot runs and matches are never ranked. Updates as records sync in.").font(.px(.caption2)).foregroundStyle(Palette.muted)
            if boards.isEmpty {
                Text("No ranked runs or matches yet.").font(.px(.callout)).foregroundStyle(Palette.muted).padding(.vertical, 20)
            }
            let columns = host ? [GridItem(.flexible(), spacing: 14, alignment: .top), GridItem(.flexible(), spacing: 14, alignment: .top)]
                               : [GridItem(.flexible(), alignment: .top)]
            LazyVGrid(columns: columns, alignment: .leading, spacing: 14) {
                ForEach(boards.teams) { b in
                    BoardSection(title: "TOP TEAMS · \(StatsText.difficulty(b.difficulty))") {
                        ForEach(b.teams.prefix(top)) { t in
                            BoardRow(rank: t.rank, title: StatsText.team(t.names), value: NumberText.grouped(t.score),
                                     detail: [StatsText.when(t.playedAtMs), t.tableLabel].filter { !$0.isEmpty }.joined(separator: " · "))
                        }
                    }
                }
                if !boards.damage.isEmpty {
                    BoardSection(title: "TOP DAMAGE") {
                        ForEach(boards.damage.prefix(top)) { p in playerRow(p) }
                    }
                }
                if !boards.healing.isEmpty {
                    BoardSection(title: "TOP HEALING") {
                        ForEach(boards.healing.prefix(top)) { p in playerRow(p) }
                    }
                }
                if !boards.arena.isEmpty {
                    BoardSection(title: "ARENA · MOST WINS") {
                        ForEach(boards.arena.prefix(top)) { a in
                            BoardRow(rank: a.rank, portrait: a.portraitID, title: a.name, value: "\(NumberText.grouped(a.wins)) W",
                                     detail: "\(NumberText.grouped(a.matches)) \(a.matches == 1 ? "match" : "matches") · \(a.winPercent)% wins · last \(StatsText.when(a.lastPlayedAtMs))")
                        }
                    }
                }
            }
        }
    }

    private func playerRow(_ p: StatsPlayerRow) -> some View {
        BoardRow(rank: p.rank, portrait: p.portraitID, title: p.name, value: NumberText.grouped(p.value),
                 detail: [StatsText.when(p.playedAtMs), p.tableLabel, StatsText.difficultyWord(p.difficulty)].filter { !$0.isEmpty }.joined(separator: " · "))
    }
}

private struct BoardSection<Content: View>: View {
    let title: String
    @ViewBuilder let content: () -> Content
    var body: some View {
        ConfigSection(title: title) { VStack(spacing: 6) { content() } }
    }
}

private struct BoardRow: View {
    let rank: Int
    var portrait: Int?
    let title: String
    let value: String
    let detail: String

    var body: some View {
        HStack(spacing: 10) {
            Text("\(rank)").font(.px(size: 18, .heavy)).foregroundStyle(rank == 1 ? Palette.gold : Palette.muted)
                .frame(minWidth: 26, alignment: .trailing)
            if let portrait { PortraitBadge(id: portrait, size: 30) }
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.px(.callout, .bold)).foregroundStyle(Palette.text).lineLimit(2).minimumScaleFactor(0.7)
                Text(detail).font(.px(.caption2)).foregroundStyle(Palette.muted).lineLimit(1).minimumScaleFactor(0.7)
            }
            Spacer(minLength: 4)
            Text(value).font(.px(size: 17, .heavy)).foregroundStyle(Palette.gold).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
    }
}

/// The frame of a stats screen: the back button (top leading, 2026-12-17), the title, the content.
struct StatsScreen<Content: View>: View {
    let title: String
    var wide = false
    /// Where the back button returns to.
    var back: BackPlace = .menu
    let onClose: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(spacing: 0) {
            // The top bar never scrolls away and starts at the screen's leading edge, as System Configuration's.
            HStack(spacing: 16) {
                backButton
                Text(title).font(.px(size: 24, .heavy)).foregroundStyle(Palette.gold)
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
            }
            .clearsWindowControls()
            .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 4)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) { content() }
                    .padding(.horizontal, 16).padding(.top, 8).padding(.bottom, 16)
                    .frame(maxWidth: wide ? 1200 : 720)
                    .frame(maxWidth: .infinity)
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .background(Palette.background.ignoresSafeArea())
        .font(.px(.body))
        .preferredColorScheme(.dark)
        .accessibilityAction(.escape, onClose)
    }

    /// Top leading, before the title, in the fixed top bar (internal for `BackButtonTests`).
    var backButton: BackButton { BackButton(place: back, escape: true, action: onClose) }
}

extension View {
    /// Presents a stats screen full screen on iOS, as a sheet on the Mac.
    func statsCover<Content: View>(isPresented: Binding<Bool>, @ViewBuilder content: @escaping () -> Content) -> some View {
        #if os(iOS)
        fullScreenCover(isPresented: isPresented, content: content)
        #else
        sheet(isPresented: isPresented) { content().frame(minWidth: 520, idealWidth: 760, minHeight: 600, idealHeight: 820) }
        #endif
    }
}
