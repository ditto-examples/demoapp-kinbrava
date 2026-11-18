import DittoSwift
import Foundation
import Observation

/// One line in a log terminal.
public struct LogLine: Identifiable, Sendable, Equatable {
    public enum Level: Int, Sendable, Comparable {
        case verbose, debug, info, warning, error
        public static func < (a: Level, b: Level) -> Bool { a.rawValue < b.rawValue }

        var tag: String {
            switch self {
            case .verbose: return "VERB"
            case .debug: return "DEBUG"
            case .info: return "INFO"
            case .warning: return "WARN"
            case .error: return "ERROR"
            }
        }
    }

    public let id: Int
    public let date: Date
    public let level: Level
    public let message: String
}

/// A ring buffer of log lines for the host's inspector terminals. Writers may call `append` from
/// any thread (Ditto's log callback runs on SDK threads); lines are batched onto the main actor
/// at most ~5 times a second so verbose Ditto logging can't flood SwiftUI.
@MainActor
@Observable
public final class LogBuffer {
    public private(set) var lines: [LogLine] = []
    public let capacity: Int

    @ObservationIgnored private let pending = PendingLines()

    public init(capacity: Int = 3000) { self.capacity = capacity }

    public nonisolated func append(_ level: LogLine.Level, _ message: String) {
        if pending.add(level, message) {
            // First line since the last flush: schedule one.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) { [weak self] in
                MainActor.assumeIsolated { self?.flush() }
            }
        }
    }

    public func clear() { lines.removeAll() }

    /// Every line as plain text (copy, support bundle).
    public func text() -> String {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return lines.map { "\(f.string(from: $0.date)) [\($0.level.tag)] \($0.message)" }.joined(separator: "\n")
    }

    private func flush() {
        let batch = pending.drain()
        guard !batch.isEmpty else { return }
        lines.append(contentsOf: batch)
        if lines.count > capacity { lines.removeFirst(lines.count - capacity) }
    }
}

/// Lock-protected staging area for `LogBuffer`.
private final class PendingLines: @unchecked Sendable {
    private let lock = NSLock()
    private var items: [LogLine] = []
    private var nextID = 0

    /// Returns true when this is the first pending line (the caller schedules a flush).
    func add(_ level: LogLine.Level, _ message: String) -> Bool {
        lock.withLock {
            items.append(LogLine(id: nextID, date: Date(), level: level, message: message))
            nextID += 1
            return items.count == 1
        }
    }

    func drain() -> [LogLine] {
        lock.withLock { defer { items.removeAll(keepingCapacity: true) }; return items }
    }
}

/// The app's own log ("[RuneRaid] …" lines). Still printed to the console, and kept for the
/// host inspector's Application Logs tab and the support bundle.
public enum AppLog {
    @MainActor public static let buffer = LogBuffer()

    public static func log(_ message: String, level: LogLine.Level = .info) {
        print("[RuneRaid] \(message)")
        Task { @MainActor in buffer.append(level, message) }
    }
}

/// Ditto's own log lines and log level (DittoLogger is process-wide; swift-sdk skill,
/// observability.md "DittoLogger" / "Routing logs into your own logger").
public enum DittoLog {
    @MainActor public static let buffer = LogBuffer()

    /// The saved level, applied before Ditto opens so startup lines use it too.
    public static var savedLevel: DittoLogLevel {
        let raw = UserDefaults.standard.object(forKey: "dittoLogLevel") as? Int
        return raw.flatMap(DittoLogLevel.init(rawValue:)) ?? .info
    }

    public static func setLevel(_ level: DittoLogLevel) {
        DittoLogger.minimumLogLevel = level
        UserDefaults.standard.set(level.rawValue, forKey: "dittoLogLevel")
        AppLog.log("Ditto log level: \(level.label)")
    }

    /// Turn on Ditto logging at the saved level and copy every line into `buffer`.
    @MainActor
    public static func startCapture() {
        DittoLogger.isEnabled = true
        DittoLogger.minimumLogLevel = savedLevel
        let buffer = Self.buffer
        // @Sendable: called on SDK threads (skill: don't touch UI state, don't call back into Ditto).
        DittoLogger.setCustomLogCallback { @Sendable level, message in
            buffer.append(LogLine.Level(level), message)
        }
    }
}

extension LogLine.Level {
    init(_ level: DittoLogLevel) {
        switch level {
        case .error: self = .error
        case .warning: self = .warning
        case .info: self = .info
        case .debug: self = .debug
        case .verbose: self = .verbose
        @unknown default: self = .info
        }
    }
}

extension DittoLogLevel {
    public static let pickerOrder: [DittoLogLevel] = [.error, .warning, .info, .debug, .verbose]

    public var label: String {
        switch self {
        case .error: return "Error"
        case .warning: return "Warning"
        case .info: return "Info"
        case .debug: return "Debug"
        case .verbose: return "Verbose"
        @unknown default: return "Level \(rawValue)"
        }
    }
}
