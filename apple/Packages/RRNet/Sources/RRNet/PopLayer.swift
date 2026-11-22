import SwiftUI

/// The pops for one party card or monster, laid over it: the card flashes in the pop's color and
/// the text (+21, -18, SHIELD, NO POWER) floats up and fades out. Twin of Android's `PopLayer`.
struct PopLayer: View {
    let pops: [Pop]
    /// A monster standing in the room's art: the flash is a soft glow, not a tinted box over the background.
    var soft = false

    var body: some View {
        ZStack {
            ForEach(pops) { PopView(pop: $0, soft: soft) }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true) // the side column's text says the same for VoiceOver
    }
}

private struct PopView: View {
    let pop: Pop
    var soft = false
    @State private var flashed = false
    @State private var risen = false
    @State private var faded = false

    private var color: Color {
        switch pop.kind {
        case .heal: Palette.ok
        // A monster's hit on a hero: that monster's own color, so you can tell which one hit you.
        case .damage: pop.source.map(Palette.monster) ?? Palette.warn
        case .info, .flash: Palette.gold
        }
    }

    var body: some View {
        ZStack {
            if soft {
                GeometryReader { geo in
                    RadialGradient(colors: [color.opacity(flashed ? 0 : 0.55), color.opacity(0)], center: .center,
                                   startRadius: 0, endRadius: min(geo.size.width, geo.size.height) * 0.5)
                }
            } else {
                RoundedRectangle(cornerRadius: 10).fill(color.opacity(flashed ? 0 : 0.45))
            }
            if !pop.text.isEmpty {
                Text(pop.text)
                    .font(.px(size: 24, .heavy))
                    .foregroundStyle(color)
                    .shadow(color: .black, radius: 0, x: 2, y: 2)
                    .lineLimit(1).minimumScaleFactor(0.5)
                    .scaleEffect(risen ? 1.1 : 0.7)
                    .offset(y: risen ? -40 : 0)
                    .opacity(faded ? 0 : 1)
            }
        }
        .onAppear {
            // A card rebuilt (fold, rotation) while a pop is still in the list doesn't replay it.
            guard Date().timeIntervalSince(pop.at) < 1 else { flashed = true; risen = true; faded = true; return }
            withAnimation(.easeOut(duration: 0.5)) { flashed = true }
            withAnimation(.spring(duration: 0.9, bounce: 0.3)) { risen = true }
            withAnimation(.easeIn(duration: 0.4).delay(0.8)) { faded = true }
        }
    }
}
