import RRFormat
import Testing

/// Final review M2: the duel's effects start over for another match, between watching and fighting, and at a tournament
/// RESTART (the match counting down again after it was live), as Cocos's scene resets on LIVE → COUNTDOWN.
@Test func fxMatchKeyResetsOnNewMatchWatchToFightAndRestart() {
    var k = DuelFxMatchKey()
    let first = k.key(base: "fight:r1m0", live: false, countingDown: true)
    #expect(k.key(base: "fight:r1m0", live: true, countingDown: false) == first)
    #expect(k.key(base: "fight:r1m0", live: true, countingDown: false) == first) // steady: the same match
    // RESTART: counting down again after it was live.
    let restarted = k.key(base: "fight:r1m0", live: false, countingDown: true)
    #expect(restarted != first)
    #expect(k.key(base: "fight:r1m0", live: false, countingDown: true) == restarted) // the same countdown
    #expect(k.key(base: "fight:r1m0", live: true, countingDown: false) == restarted)
    // A tie's replay: live, the result, then a countdown again.
    _ = k.key(base: "fight:r1m0", live: false, countingDown: false)
    let replay = k.key(base: "fight:r1m0", live: false, countingDown: true)
    #expect(replay != restarted)
    // Another match, and watching then fighting the same match id: each a new key.
    let next = k.key(base: "fight:r1m1", live: false, countingDown: true)
    #expect(next != replay)
    let watch = k.key(base: "watch:r1m2", live: true, countingDown: false)
    #expect(k.key(base: "fight:r1m2", live: false, countingDown: true) != watch)
}
