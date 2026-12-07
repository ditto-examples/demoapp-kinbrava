import CoreGraphics
import Foundation

/// The duel hand's drag (decision 7): when a drag starts, when a release casts, and the aim's progress. Today's SwiftUI
/// thresholds (`DragGesture(minimumDistance: 8)`, a drag up past 90 pt, `predictedEndTranslation` above -260, the aim over
/// 150 pt), with the flick taken from the release velocity, since SpriteKit has no predicted end: a release casts as a
/// flick when `dy + vy × 0.2 < -260`. Screen sense: y grows down, so up is negative. The velocity is measured by the scene
/// over the last 0.1 s of the drag.
public enum DuelDragRule {
    /// A touch moving at least this far is a drag (less is a tap).
    public static let startDistance: CGFloat = 8
    /// A release this far up casts (1v1, or 2v2 onto no hero).
    public static let castLift: CGFloat = 90
    /// A release whose predicted end is above this casts (a flick up).
    public static let flickPredicted: CGFloat = -260
    /// How far ahead the release velocity predicts the end.
    public static let velocityLookahead: TimeInterval = 0.2
    /// The aim's full progress, in points.
    static let aimReach: CGFloat = 150

    public static func started(_ translation: CGVector) -> Bool { hypot(translation.dx, translation.dy) >= startDistance }

    /// Dragged up past `castLift`, or flicked up.
    public static func flung(translation: CGVector, velocity: CGVector) -> Bool {
        translation.dy < -castLift || translation.dy + velocity.dy * CGFloat(velocityLookahead) < flickPredicted
    }

    /// The aim's progress (the client clamps it to 0…1): 1v1, how far up over 150 pt; 2v2, full over a hero, else how far in
    /// any direction over 150 pt.
    public static func aimProgress(oneVOne: Bool, translation: CGVector, overHero: Bool) -> Double {
        if oneVOne { return Double(-translation.dy / aimReach) }
        return overHero ? 1 : Double(hypot(translation.dx, translation.dy) / aimReach)
    }
}
