import CoreGraphics
import RRFormat
import Testing

// Task 8: the duel's drag rule (decision 7), the SwiftUI hand's thresholds today (ArenaView: minimumDistance 8, a drag up of
// 90 pt, `predictedEndTranslation` above -260, and the aim progress over 150 pt), now with the flick from the velocity.
// Screen sense: y grows down, so up is negative.
@Suite struct DuelDragRuleTests {
    @Test func dragStartsAtEight() {
        #expect(!DuelDragRule.started(CGVector(dx: 0, dy: -7.9)))
        #expect(DuelDragRule.started(CGVector(dx: 0, dy: -8)))
        #expect(DuelDragRule.started(CGVector(dx: 6, dy: 6))) // 8.49 pt along the diagonal
        #expect(!DuelDragRule.started(CGVector(dx: 5, dy: 5)))
        #expect(DuelDragRule.startDistance == 8)
    }

    @Test func flingByDistanceAndByVelocity() {
        // By distance: past 90 pt up.
        #expect(DuelDragRule.flung(translation: CGVector(dx: 0, dy: -91), velocity: .zero))
        #expect(!DuelDragRule.flung(translation: CGVector(dx: 0, dy: -90), velocity: .zero))
        // By velocity: dy + vy × 0.2 below -260.
        #expect(DuelDragRule.flung(translation: CGVector(dx: 0, dy: -40), velocity: CGVector(dx: 0, dy: -1_200))) // -280
        #expect(!DuelDragRule.flung(translation: CGVector(dx: 0, dy: -40), velocity: CGVector(dx: 0, dy: -1_000))) // -240
        // Down or sideways never casts.
        #expect(!DuelDragRule.flung(translation: CGVector(dx: 300, dy: 40), velocity: CGVector(dx: 2_000, dy: 500)))
        #expect(DuelDragRule.castLift == 90 && DuelDragRule.flickPredicted == -260 && DuelDragRule.velocityLookahead == 0.2)
    }

    @Test func aimProgressMatchesToday() {
        // 1v1: how far up, over 150 pt (the client clamps to 0…1).
        #expect(DuelDragRule.aimProgress(oneVOne: true, translation: CGVector(dx: 40, dy: -75), overHero: false) == 0.5)
        #expect(DuelDragRule.aimProgress(oneVOne: true, translation: CGVector(dx: 0, dy: -300), overHero: true) == 2)
        // 2v2: over a hero, full; else how far in any direction, over 150 pt.
        #expect(DuelDragRule.aimProgress(oneVOne: false, translation: CGVector(dx: 3, dy: 4), overHero: true) == 1)
        #expect(DuelDragRule.aimProgress(oneVOne: false, translation: CGVector(dx: 90, dy: -120), overHero: false) == 1)
        #expect(DuelDragRule.aimProgress(oneVOne: false, translation: CGVector(dx: 45, dy: 60), overHero: false) == 0.5)
    }
}
