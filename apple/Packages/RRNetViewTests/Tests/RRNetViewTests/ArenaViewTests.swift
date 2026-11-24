#if os(macOS)
import AppKit
import SwiftUI
import Testing
@testable import RRNet

/// The PvP Arena's opponent card keeps one height for the whole match (user, 2026-11-22: "the enemy card is growing and
/// shrinking - it should be static in height"): idle, INCOMING!, armed (a picked card), a glowing weakness and knocked
/// out are laid out headless here, at the default and the fight's largest text size, and must all be the same height.
/// `RR_VIEWTEST_SHOTS=<dir>` also writes PNGs of the states (the review's screenshots of what can't be seen without a
/// second phone aiming at you).
@MainActor
struct ArenaViewTests {
    private let look = OpponentLook(name: "Mirabella", classID: "mage", portraitID: 3, hp: 180, maxHp: 300, glow: nil,
                                    knockedOut: false, shielded: false)
    private let bolt = RaidCard(wireID: 2, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false,
                                targetsAll: false)

    private func states(compact: Bool, large: Bool) -> [(String, OpponentCardFace)] {
        [("idle", OpponentCardFace(opponent: look, incoming: nil, ring: nil, compact: compact, large: large)),
         ("incoming", OpponentCardFace(opponent: look, incoming: bolt, ring: RaidElement.fire.color, compact: compact, large: large)),
         ("armed", OpponentCardFace(opponent: OpponentLook(name: "Mirabella", classID: "mage", portraitID: 3, hp: 180, maxHp: 300,
                                                           glow: nil, knockedOut: false, shielded: true),
                                    incoming: nil, ring: Palette.gold, compact: compact, large: large)),
         ("weak-ko", OpponentCardFace(opponent: OpponentLook(name: "Mirabella", classID: "mage", portraitID: 3, hp: 0, maxHp: 300,
                                                             glow: .poison, knockedOut: true, shielded: false),
                                      incoming: nil, ring: nil, compact: compact, large: large))]
    }

    private func height(_ view: some View, width: CGFloat, size: DynamicTypeSize) -> CGFloat {
        NSHostingController(rootView: view.environment(\.dynamicTypeSize, size))
            .sizeThatFits(in: CGSize(width: width, height: 1000)).height
    }

    @Test func opponentCardKeepsOneHeight() {
        for (compact, large, width) in [(false, false, 343.0), (true, false, 343.0), (false, true, 520.0), (true, false, 170.0)] {
            for size in [DynamicTypeSize.large, PlayerView.fightTextCap] {
                let heights = states(compact: compact, large: large).map { height($0.1, width: width, size: size) }
                #expect(Set(heights).count == 1, "compact \(compact) large \(large) w \(width) \(size): \(heights)")
            }
        }
    }

    /// The party's cards fit the height the duel gives the party (`ArenaDuelLayout`), so the clipped party area never cuts
    /// a card or the gauge off: the cards' ideal height (laid out for that height, unconstrained) is at most the split's,
    /// for 1v1 and the 2v2 mock, on an iPhone SE, a large iPhone, the same in landscape, and a wide (large-card) column.
    /// Your card always fits; in portrait every card does (in phone landscape the 2v2 teammate gives way). Your gauge is
    /// at least `ArenaLayout.gaugeDp`. (On the Mac host the text doesn't scale with `dynamicTypeSize`, so the xxLarge pass
    /// checks the layout at the default text size with the 1.3 layout scale; the text size itself is checked on the
    /// simulator screenshots.)
    @Test func partyFitsItsSplit() {
        let me = ArenaPartyMember(name: "Freya", portraitID: 1, classID: "warrior", hp: 353, maxHp: 420, powerMilli: 4_600, maxPower: 10,
                                  isMe: true, chips: [ArenaChip(text: "SHIELD UP", color: Palette.gold),
                                                      ArenaChip(text: "WEAK: FIRE", color: RaidElement.fire.color)])
        let mate = ArenaPartyMember(name: "Borin", portraitID: 9, classID: "cleric", hp: 165, maxHp: 300, powerMilli: 2_550,
                                    maxPower: 10, isMe: false)
        // Duel areas (pt) from the scratch simulators: iPhone SE (tight), 17 Pro Max portrait and landscape, iPad mini.
        for (w, h) in [(343, 520), (408, 760), (720, 330), (712, 960)] {
            for members in [[me], [mate, me]] {
                for size in [DynamicTypeSize.large, PlayerView.fightTextCap] {
                    let d = ArenaDuelLayout.of(widthDp: w, heightDp: h, messageScale: 1, fontScale: size == .large ? 1 : 1.3,
                                               tight: h < 720, partySize: members.count)
                    let party = CGFloat(d.split.party)
                    let all = idealHeight(members, partyHeight: party, width: CGFloat(d.columnWidth), large: d.large, size: size)
                    let meAlone = idealHeight([me], partyHeight: party, width: CGFloat(d.columnWidth), large: d.large, size: size)
                    // Your card always fits; teammates may give way (ArenaPartyArea's ViewThatFits), never in portrait.
                    #expect(meAlone <= party + 0.5, "\(w)×\(h) \(size): your card needs \(meAlone), split gives \(party)")
                    if h >= 520 { #expect(all <= party + 0.5, "\(w)×\(h) \(members.count) member(s) \(size): needs \(all), split gives \(party)") }
                }
            }
        }
        #expect(ArenaMemberCard.gaugeHeight(isMe: true, large: false) >= CGFloat(ArenaLayout.gaugeDp))
        #expect(ArenaMemberCard.gaugeHeight(isMe: true, large: true) >= CGFloat(ArenaLayout.gaugeDp))
    }

    /// The party cards' own height, laid out for a party area `partyHeight` tall, with no height limit.
    private func idealHeight(_ members: [ArenaPartyMember], partyHeight: CGFloat, width: CGFloat, large: Bool, size: DynamicTypeSize) -> CGFloat {
        let stack = ArenaPartyStack(members: members, height: partyHeight, large: large).environment(\.dynamicTypeSize, size)
        return NSHostingController(rootView: stack).sizeThatFits(in: CGSize(width: width, height: .infinity)).height
    }

    @Test func writeShots() throws {
        guard let dir = ProcessInfo.processInfo.environment["RR_VIEWTEST_SHOTS"] else { return }
        for (name, size) in [("default", DynamicTypeSize.large), ("xxlarge", PlayerView.fightTextCap)] {
            for (compact, tag) in [(false, "regular"), (true, "compact")] {
                let row = HStack(alignment: .top, spacing: 12) {
                    ForEach(Array(states(compact: compact, large: false).enumerated()), id: \.offset) { _, s in s.1.frame(width: 300) }
                }
                .padding(12).background(Color.black).environment(\.dynamicTypeSize, size)
                let r = ImageRenderer(content: row)
                r.scale = 2
                if let tiff = r.nsImage?.tiffRepresentation, let png = NSBitmapImageRep(data: tiff)?.representation(using: .png, properties: [:]) {
                    try png.write(to: URL(fileURLWithPath: dir).appendingPathComponent("opponent-card-states-\(tag)-\(name).png"))
                }
            }
        }
    }
}
#endif
