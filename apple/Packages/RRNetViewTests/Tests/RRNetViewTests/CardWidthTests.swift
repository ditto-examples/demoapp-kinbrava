#if os(macOS)
import AppKit
import SwiftUI
import Testing
@testable import RRNet

/// Regression test for the fight screen wider than the phone, found on an iPhone 14 (2026-11-21): once the 192×160 card
/// pictures were installed, each `PlayingCard` reported its picture's filled size (`scaledToFill`), so a hand of four
/// cards (and the whole fight column) grew past a 390 pt screen. The cards are laid out headless here, as the hand lays
/// them out, and must fit the width they are offered.
@MainActor
struct CardWidthTests {
    /// A card with an installed picture (art/cards → Resources/Cards).
    private func card(_ id: String, _ name: String) -> RaidCard {
        RaidCard(wireID: 1, name: name, cost: 2, element: .physical, damage: 12, freezes: false, shatters: false, targetsAll: false,
                 summary: "Deal 12 to one monster", cardID: id)
    }

    private func width(of view: some View, offered: CGFloat) -> CGFloat {
        NSHostingController(rootView: view).sizeThatFits(in: CGSize(width: offered, height: 160)).width
    }

    @Test func thePicturesAreInstalled() {
        #expect(CardArt.cgImage(cardID: "cleave") != nil, "the test needs a real card picture")
    }

    /// An iPhone 14 / 17 portrait hand, as `PlayerView.liveHand` lays it out: 390 pt less the screen's 16 pt sides, the
    /// row's 4 pt sides, four cards 8 pt apart (about 81 pt a card).
    @Test func fourCardsFitA390PointPhone() {
        let hand = HStack(spacing: 8) {
            ForEach(["cleave", "fireball", "frost_bolt", "backstab"], id: \.self) { id in
                PlayingCard(card: card(id, id.capitalized), affordable: true, lifted: false, glowMatch: false, comboHint: false)
            }
        }
        .padding(.horizontal, 4)
        let offered: CGFloat = 390 - 32
        #expect(width(of: hand, offered: offered) <= offered + 0.5)
    }

    /// One card never asks for more than its maximum width (132 pt), however much it is offered.
    @Test func aCardStaysWithinItsMaximumWidth() {
        let one = PlayingCard(card: card("cleave", "Cleave"), affordable: true, lifted: false, glowMatch: false, comboHint: false)
        #expect(width(of: one, offered: 1000) <= PlayingCard.maxWidth + 0.5)
        #expect(width(of: one, offered: 80) <= 80.5)
    }
}
#endif
