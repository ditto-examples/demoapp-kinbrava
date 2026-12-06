import Foundation
import RRFormat
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

/// GRAPHICS in force on this device: the saved choice (`PhoneSettings.effects` / `HostSettings.effects`, or `RR_EFFECTS`
/// for one launch), which the app's `TableClient` / `TableHost` hand over here, and what the device says right now (Reduce
/// Motion, Low Power Mode, a serious or critical thermal state). `EffectsChoice.reduced` decides. Main thread.
@MainActor
enum GraphicsSetting {
    /// Posted when `choice` changes (the duel scenes re-read their level).
    static let changed = Notification.Name("RRGraphicsChoiceChanged")

    static var choice: EffectsChoice = .auto {
        didSet { if choice != oldValue { NotificationCenter.default.post(name: changed, object: nil) } }
    }

    static var reduceMotion: Bool {
        #if canImport(UIKit)
        UIAccessibility.isReduceMotionEnabled
        #else
        NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
        #endif
    }

    static var lowPower: Bool { ProcessInfo.processInfo.isLowPowerModeEnabled }

    static var hot: Bool {
        let t = ProcessInfo.processInfo.thermalState
        return t == .serious || t == .critical
    }

    /// The level the duel runs at now.
    static var reducedNow: Bool { EffectsChoice.reduced(choice, reduceMotion: reduceMotion, lowPower: lowPower, hot: hot) }

    /// The settings screen's line under the picks: what is in force and why.
    static var statusLine: String {
        if reduceMotion { return "NOW · Reduced effects (Reduce Motion is on)" }
        switch choice {
        case .full: return "NOW · Full effects"
        case .reduced: return "NOW · Reduced effects"
        case .auto:
            if let why = EffectsChoice.autoReason(lowPower: lowPower, hot: hot) { return "NOW · Reduced effects (\(why))" }
            return "NOW · Full effects"
        }
    }
}

/// The effects level in force, read live (plan 2026-12-04 Task 10; global constraints, "Effects level"): the GRAPHICS
/// choice with Reduce Motion, Low Power Mode and the thermal state (`GraphicsSetting`). iOS and iPadOS hear Reduce Motion
/// from `UIAccessibility`, macOS from NSWorkspace's display options; both hear the power and thermal notifications and the
/// choice changing. `onChange` runs on the main thread whenever the level in force changes (the duel scene sets
/// `FxEngine.level` there).
@MainActor
final class MotionPreference {
    /// The effects run at the reduced level (or `override` says so).
    private(set) var reduced: Bool
    var onChange: ((Bool) -> Void)?
    /// Tests: replaces the computed level while set; nil follows the device and the choice again.
    var override: Bool? { didSet { update() } }

    private var tokens: [NSObjectProtocol] = []

    init() {
        reduced = GraphicsSetting.reducedNow
        let center = NotificationCenter.default
        var names: [(NotificationCenter, Notification.Name)] = [
            (center, GraphicsSetting.changed),
            (center, .NSProcessInfoPowerStateDidChange),
            (center, ProcessInfo.thermalStateDidChangeNotification),
        ]
        #if canImport(UIKit)
        names.append((center, UIAccessibility.reduceMotionStatusDidChangeNotification))
        #else
        names.append((NSWorkspace.shared.notificationCenter, NSWorkspace.accessibilityDisplayOptionsDidChangeNotification))
        #endif
        for (c, name) in names {
            let token = c.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.update() }
            }
            tokens.append(token)
        }
    }

    deinit {
        #if canImport(UIKit)
        tokens.forEach { NotificationCenter.default.removeObserver($0) }
        #else
        // The Reduce Motion token belongs to NSWorkspace's centre; removing a token from a centre that doesn't hold it
        // is harmless, so both get every token.
        tokens.forEach { NotificationCenter.default.removeObserver($0); NSWorkspace.shared.notificationCenter.removeObserver($0) }
        #endif
    }

    private func update() {
        let now = override ?? GraphicsSetting.reducedNow
        guard now != reduced else { return }
        reduced = now
        onChange?(now)
    }
}
