import SwiftUI

/// After joining, before the host starts the room: everyone at the table and your live connection to
/// the host. Your hero is locked in (no shelf here). The way out is the LEAVE button in the header.
struct LobbyView: View {
    let client: TableClient
    let host: HubPeer?
    /// Wide screens (unfolded foldable, landscape): the adventurers and the connection side by side.
    var wide = false
    let onLeave: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("LOBBY · TABLE \(client.code)").font(.px(size: 22, .bold)).foregroundStyle(Palette.gold)
                    // Event mode on the host: "Table 4 · DevCon".
                    if let label = client.tableEventText {
                        Text(label).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                            .accessibilityLabel("Event: \(label)")
                    }
                    TimelineView(.periodic(from: .now, by: 0.5)) { context in
                        let dots = String(repeating: ".", count: Int(context.date.timeIntervalSince1970 * 2) % 4)
                        Text("Waiting for the host to start\(dots)").font(.px(.callout)).foregroundStyle(Palette.muted)
                    }
                }

                if dittoOffice { DittoOfficeLobbyBanner() }

                if wide {
                    HStack(alignment: .top, spacing: 16) {
                        VStack(alignment: .leading, spacing: 14) { adventurers; difficulty }.frame(maxWidth: .infinity)
                        VStack(alignment: .leading, spacing: 14) { connection }.frame(maxWidth: .infinity)
                    }
                } else {
                    adventurers
                    difficulty
                    connection
                }
            }
            .padding(.bottom, 12)
        }
    }

    @ViewBuilder
    private var adventurers: some View {
        Text("ADVENTURERS · \(heroes.count)").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
        // Always one row (a table seats up to 4); a full table uses compact cards.
        HStack(alignment: .top, spacing: heroes.count >= 4 ? 6 : 10) {
            ForEach(heroes) { hero in
                LobbyHeroCard(hero: hero, isMe: hero.slot == client.mySlot, compact: heroes.count >= 4)
            }
            if heroes.count < 3 { ForEach(heroes.count..<3, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) } }
        }
    }

    /// Pick a difficulty; the table goes with the majority (a tie goes to the easier).
    @ViewBuilder
    private var difficulty: some View {
        let mine = heroes.first { $0.slot == client.mySlot }?.vote
        let fixed = client.difficultySetByHost
        Text(fixed ? "DIFFICULTY · SET BY HOST" : "DIFFICULTY · VOTE").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
        HStack(spacing: 8) {
            ForEach(RaidDifficulty.allCases) { d in
                Button { client.voteDifficulty(d) } label: {
                    VStack(spacing: 2) {
                        Text(d.title).font(.px(.callout, .bold))
                        Text(client.catalog?.reviveText(d) ?? "").font(.px(size: 10)).foregroundStyle(Palette.muted)
                        Text("\(heroes.filter { $0.vote == d }.count) vote\(heroes.filter { $0.vote == d }.count == 1 ? "" : "s")")
                            .font(.px(size: 10, .bold)).foregroundStyle(Palette.text)
                    }
                    .foregroundStyle(mine == d ? Palette.background : Palette.gold)
                    .frame(maxWidth: .infinity).padding(.vertical, 8)
                    .background(mine == d ? Palette.gold : Palette.panel, in: RoundedRectangle(cornerRadius: 8))
                    .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.6), lineWidth: 1.5))
                }
                .buttonStyle(.plain)
                .disabled(fixed)
                .opacity(fixed && client.difficulty != d ? 0.4 : 1)
                .accessibilityLabel("\(d.title), \(client.catalog?.reviveText(d) ?? "")\(mine == d ? ", your vote" : "")")
            }
        }
        Text(dittoOffice ? "Ditto Office has its own numbers; the difficulty counts from the run after."
             : fixed ? "The host set this raid to \(client.difficulty?.title ?? "NORMAL"); votes don't count."
                   : "The raid will be \(client.difficulty?.title ?? "NORMAL"). Most votes wins; a tie goes to the easier.")
            .font(.px(.caption)).foregroundStyle(Palette.text)
    }

    @ViewBuilder
    private var connection: some View {
        Text("YOUR CONNECTION TO THE HOST").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
        ConnectionPanel(peer: host)
    }

    private var heroes: [PlayerHero] { (client.raid?.heroes ?? []).sorted { $0.slot < $1.slot } }

    /// The host picked the hidden level for the next run (PhaseChange.special_run).
    private var dittoOffice: Bool { client.specialRun == RaidSpecialRun.dittoOffice }
}

/// "Ditto Office" in a joined phone's lobby: the host picked the hidden level for the next run.
/// Android's twin is `DittoOfficeLobbyBanner` in MainActivity.kt.
struct DittoOfficeLobbyBanner: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(DittoOfficeText.title).font(.px(size: 24, .heavy)).foregroundStyle(Palette.gold)
            Text(DittoOfficeText.lobbyLine).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
            Text("The host opened the hidden level: Adam Fish, one room.").font(.px(.caption)).foregroundStyle(Palette.muted)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 10))
        .overlay(RoundedRectangle(cornerRadius: 10).stroke(Palette.gold, lineWidth: 2))
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Ditto Office. \(DittoOfficeText.lobbyLine)")
    }
}

/// A player in the lobby: framed portrait, name, class emblem.
struct LobbyHeroCard: View {
    let hero: PlayerHero
    let isMe: Bool
    /// Four at the table: thinner frame, smaller portrait, class as an emblem only.
    var compact = false

    var body: some View {
        VStack(spacing: compact ? 3 : 4) {
            PortraitBadge(id: hero.portraitID, size: compact ? 44 : 56)
            Text(hero.name.isEmpty ? "Adventurer" : hero.name).font(.px(size: compact ? 12 : 14, .bold))
                .foregroundStyle(isMe ? Palette.gold : Palette.text).lineLimit(1).minimumScaleFactor(0.6)
            HStack(spacing: 3) {
                ClassEmblem(classID: hero.classID, size: compact ? 18 : 16)
                if !compact { Text(hero.classID.capitalized).font(.px(.caption2)).foregroundStyle(Palette.muted) }
            }
            if hero.bot {
                BotTag() // bots don't vote; the people at the table decide
            } else {
                Text(hero.vote?.title ?? "NO VOTE").font(.px(size: compact ? 9 : 10, .bold))
                    .foregroundStyle(hero.vote == nil ? Palette.muted : Palette.gold)
            }
        }
        .padding(.horizontal, compact ? 12 : 22).padding(.top, compact ? 14 : 22).padding(.bottom, compact ? 14 : 24)
        .frame(maxWidth: .infinity)
        .background(FramePanel("hero_card_frame", pixelScale: compact ? 0.28 : 0.5))
        .overlay(alignment: .top) {
            if isMe {
                Text("YOU").font(.px(size: 10, .bold)).foregroundStyle(Palette.background)
                    .padding(.horizontal, 8).padding(.vertical, 2).background(Palette.gold, in: Capsule()).offset(y: -6)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(isMe ? "You, " : "")\(hero.name),\(hero.bot ? " bot," : "") \(hero.classID), \(hero.vote.map { "votes \($0.rawValue)" } ?? "no vote yet")")
    }
}

/// Live connection to the host: big ping, link type, and a scrolling pixel bar graph of the last
/// minute of round trips (one Ping a second), colored by how fast each one was.
struct ConnectionPanel: View {
    let peer: HubPeer?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text(peer?.rttMs.map(String.init) ?? "—").font(.px(size: 40, .bold)).foregroundStyle(PingColor.of(peer?.rttMs))
                Text("ms").font(.px(.callout, .bold)).foregroundStyle(Palette.muted)
                Spacer()
                VStack(alignment: .trailing, spacing: 2) {
                    Text(peer.map { LinkNames.describe($0.transports) } ?? "connecting…").font(.px(.callout, .bold)).foregroundStyle(Palette.gold)
                    Text(peer?.openTopics.contains(.ctrl) == true ? "connected" : "reconnecting…")
                        .font(.px(.caption2)).foregroundStyle(peer?.openTopics.contains(.ctrl) == true ? Palette.ok : Palette.warn)
                }
            }
            // Same graph as the host's player cards (DemoViews RttSparkline).
            RttSparkline(values: peer?.rttHistory ?? [], color: Palette.gold)
                .frame(height: 110)
                .background(Color.black.opacity(0.35), in: Rectangle())
            Text("Ping to the host, last 60 seconds · dashed line = 100 ms").font(.px(size: 10)).foregroundStyle(Palette.muted)
            HStack {
                stat("MEDIAN", peer?.rttMedianMs.map { "\($0) ms" } ?? "—")
                stat("WORST", (peer?.rttHistory.max()).map { "\($0) ms" } ?? "—")
                stat("JITTER", jitter.map { "\($0) ms" } ?? "—")
                stat("MSG/S", peer.map { "\(($0.receivedPerSec[.ctrl] ?? 0) + ($0.receivedPerSec[.live] ?? 0))" } ?? "—")
            }
        }
        .padding(.horizontal, 24).padding(.vertical, 24)
        .background(FramePanel("hero_card_frame"))
    }

    /// Average change between consecutive pings over the last 20.
    private var jitter: Int? {
        guard let h = peer?.rttHistory.suffix(20), h.count > 2 else { return nil }
        let a = Array(h)
        return zip(a, a.dropFirst()).map { abs($0 - $1) }.reduce(0, +) / (a.count - 1)
    }

    private func stat(_ label: String, _ value: String) -> some View {
        VStack(spacing: 1) {
            Text(value).font(.px(size: 15, .bold)).foregroundStyle(Palette.text)
            Text(label).font(.px(size: 9, .semibold)).foregroundStyle(Palette.muted)
        }
        .frame(maxWidth: .infinity)
    }
}

/// The ping steps' colours (`PingBand`, RRFormat): green, yellow, red; muted with no reading.
enum PingColor {
    static func of(_ ms: Int?) -> Color {
        guard let ms else { return Palette.muted }
        switch PingBand.of(ms) {
        case .good: return Palette.ok
        case .fair: return Palette.gold
        case .poor: return Palette.warn
        }
    }
}
