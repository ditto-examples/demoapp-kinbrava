import Foundation

/// Runs an app's launch work once per process, however many windows (scenes) appear.
///
/// Each SwiftUI window runs its own `.task`. On the Mac a second window (File → New Window, or a session macOS
/// restored with several windows) used to repeat the whole launch: a second Ditto open on the locked store and the
/// `RR_HOST_BOTS` bots seated again. The apps now use one `Window` on macOS, and keep this gate as well so no
/// future scene can repeat the launch. Hold one per process (the `App`'s `@State`).
@MainActor
public final class LaunchOnce {
    public private(set) var claimed = false

    public init() {}

    /// True for the first caller only; every later caller skips the launch work.
    public func claim() -> Bool {
        guard !claimed else { return false }
        claimed = true
        return true
    }
}

/// One host bot asked for by `RR_HOST_BOTS=warrior:good,cleric:expert` (test runs).
public struct HostBotSpec: Equatable, Sendable {
    public let classID: String
    /// `good` / `expert` / …; nil when the spec has none (the caller's default, Good).
    public let level: String?

    public init(classID: String, level: String?) {
        self.classID = classID
        self.level = level
    }

    /// The switch's value, in order; blanks and stray commas are skipped.
    public static func parse(_ value: String?) -> [HostBotSpec] {
        (value ?? "").split(separator: ",").compactMap { raw in
            let parts = raw.split(separator: ":", omittingEmptySubsequences: false)
                .map { $0.trimmingCharacters(in: .whitespaces) }
            guard let classID = parts.first, !classID.isEmpty else { return nil }
            let level = parts.count > 1 && !parts[1].isEmpty ? parts[1] : nil
            return HostBotSpec(classID: classID, level: level)
        }
    }
}
