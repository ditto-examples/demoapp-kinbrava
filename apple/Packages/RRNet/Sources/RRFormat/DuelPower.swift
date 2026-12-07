import Foundation

/// Task 6b round 2: a host-run tournament duel's power gauge between the host's States, so it fills smoothly as the Arena's
/// and the Raid's do: the last State's power plus the refill since that State arrived, never above the max. The host's
/// next State is the truth and replaces it. The same sums as the shared `PowerBar` (thousandths of a point; elapsed ms ×
/// points a second). Kotlin twin: android/core `DuelPower` (same vectors in both tests).
public enum DuelPower {
    /// Thousandths of a point at `nowMs`: `stateMilli` (arrived at `stateAtMs`) + `refillPerSecond` per second, capped at
    /// `maxPower`.
    public static func milli(stateMilli: Int, stateAtMs: Int64, nowMs: Int64, refillPerSecond: Int, maxPower: Int) -> Int {
        let elapsed = max(0, nowMs - stateAtMs)
        let value = Int64(stateMilli) + elapsed * Int64(refillPerSecond)
        return Int(min(value, Int64(maxPower) * 1000))
    }
}
