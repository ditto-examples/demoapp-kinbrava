import Testing
import RRFormat

/// The squeezed layout's single feedback line shows whichever came last, the hit on you or your cast result, and a
/// room change clears both (review I1). Kotlin twin: `FeedbackLineTest` in android/net.
struct FeedbackLineTests {
    @Test func aCastAfterAHitShowsTheCast() {
        #expect(FeedbackLine.latest(hurtSeq: 1, castSeq: 2) == .cast)
    }

    @Test func aHitAfterACastShowsTheHit() {
        #expect(FeedbackLine.latest(hurtSeq: 3, castSeq: 2) == .hurt)
    }

    @Test func eitherAloneShows() {
        #expect(FeedbackLine.latest(hurtSeq: 1, castSeq: nil) == .hurt)
        #expect(FeedbackLine.latest(hurtSeq: nil, castSeq: 1) == .cast)
        #expect(FeedbackLine.latest(hurtSeq: nil, castSeq: nil) == nil)
    }

    @Test func aNewRoomClearsTheLine() {
        #expect(!FeedbackLine.keepAcross(previousRoom: 1, room: 2))
        #expect(!FeedbackLine.keepAcross(previousRoom: nil, room: 0))
        #expect(FeedbackLine.keepAcross(previousRoom: 2, room: 2))
    }
}
