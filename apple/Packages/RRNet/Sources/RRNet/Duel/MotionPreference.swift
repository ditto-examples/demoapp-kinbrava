import Foundation
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

/// The system's Reduce Motion, read live (plan 2026-12-04 Task 10; global constraints, "Effects level"): on Apple it is the
/// effects module's reduced level. iOS and iPadOS read `UIAccessibility.isReduceMotionEnabled` and its notification;
/// macOS reads `NSWorkspace.accessibilityDisplayShouldReduceMotion` and NSWorkspace's display-options notification.
/// `onChange` runs on the main thread whenever the value in force changes (the duel scene sets `FxEngine.level` there).
@MainActor
final class MotionPreference {
    /// Reduce Motion is on (or `override` says so).
    private(set) var reduced: Bool
    var onChange: ((Bool) -> Void)?
    /// Tests: replaces the system's value while set; nil follows the system again.
    var override: Bool? { didSet { update() } }

    private var token: NSObjectProtocol?

    init() {
        reduced = Self.system
        #if canImport(UIKit)
        token = NotificationCenter.default.addObserver(forName: UIAccessibility.reduceMotionStatusDidChangeNotification, object: nil,
                                                       queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.update() }
        }
        #else
        token = NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.accessibilityDisplayOptionsDidChangeNotification,
                                                                  object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.update() }
        }
        #endif
    }

    deinit {
        guard let token else { return }
        #if canImport(UIKit)
        NotificationCenter.default.removeObserver(token)
        #else
        NSWorkspace.shared.notificationCenter.removeObserver(token)
        #endif
    }

    private static var system: Bool {
        #if canImport(UIKit)
        UIAccessibility.isReduceMotionEnabled
        #else
        NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
        #endif
    }

    private func update() {
        let now = override ?? Self.system
        guard now != reduced else { return }
        reduced = now
        onChange?(now)
    }
}
