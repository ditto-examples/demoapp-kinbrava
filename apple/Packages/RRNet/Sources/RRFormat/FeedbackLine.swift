/// The squeezed layout's single feedback line (short one-column screens, elite and boss rooms): whichever came last,
/// the hit on you or your cast result, compared by the client's feedback sequence (`seq` on `HurtFeedback` and
/// `CastFeedback`). Both are cleared when the room changes. Kotlin twin: `FeedbackLine` in android/net.
public enum FeedbackLine: Equatable, Sendable {
    case hurt
    case cast

    public static func latest(hurtSeq: Int?, castSeq: Int?) -> FeedbackLine? {
        if let hurtSeq, castSeq.map({ hurtSeq > $0 }) ?? true { return .hurt }
        return castSeq == nil ? nil : .cast
    }

    /// A PhaseChange for `room`: the last hit and cast result stay only if it's the same room.
    public static func keepAcross(previousRoom: Int?, room: Int) -> Bool { previousRoom == room }
}
