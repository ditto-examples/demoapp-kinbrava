import RRFormat
import Testing

// Task 6b round 2: a tournament duel's gauge between the host's States (`DuelPower`): the State's power plus the refill since
// it arrived, never above the max. Kotlin twin: android/core `DuelPowerTest`, the same vectors.
@Suite struct DuelPowerTests {
    /// stateMilli, stateAtMs, nowMs, refillPerSecond, maxPower → milli.
    private let vectors: [[Int]] = [
        [3_000, 10_000, 10_000, 1, 10, 3_000],   // at the State: its own number
        [3_000, 10_000, 10_050, 1, 10, 3_050],   // 50 ms later: +0.05 point at 1 a second
        [3_000, 10_000, 10_100, 1, 10, 3_100],
        [3_000, 10_000, 11_500, 1, 10, 4_500],
        [3_000, 10_000, 9_900, 1, 10, 3_000],    // a clock before the State: no refill, never less
        [9_950, 10_000, 10_100, 1, 10, 10_000],  // capped at the max
        [10_000, 10_000, 15_000, 1, 10, 10_000], // full stays full
        [0, 10_000, 10_250, 2, 10, 500],         // the room's own rate
        [4_000, 10_000, 20_000, 0, 10, 4_000],   // no refill
        [12_000, 10_000, 10_000, 1, 10, 10_000], // never more than the max, even from the State
        [2_500, 10_000, 13_000, 1, 6, 5_500],    // another max
    ]

    @Test func refillsFromTheStateUpToTheMax() {
        for v in vectors {
            #expect(DuelPower.milli(stateMilli: v[0], stateAtMs: Int64(v[1]), nowMs: Int64(v[2]), refillPerSecond: v[3], maxPower: v[4]) == v[5],
                    "vector \(v)")
        }
    }
}
