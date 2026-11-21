import Foundation

/// Scores and other big numbers players see, written the same on every platform: a comma every three digits,
/// whatever the device's locale ("8,202", never "8202" or "8.202"). The Kotlin twin is `NumberText` in
/// shared/…/rules (Android). Use it instead of interpolating the number into a SwiftUI `Text`, which would
/// format it with the locale's separator.
public enum NumberText {
    public static func grouped<T: BinaryInteger>(_ n: T) -> String {
        let digits = String(n.magnitude)
        var out = n < 0 ? "-" : ""
        for (i, c) in digits.enumerated() {
            if i > 0 && (digits.count - i) % 3 == 0 { out.append(",") }
            out.append(c)
        }
        return out
    }
}
