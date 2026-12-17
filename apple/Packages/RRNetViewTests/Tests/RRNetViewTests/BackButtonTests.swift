#if os(macOS)
import AppKit
import RRFormat
import SwiftUI
import Testing
@testable import RRNet

/// One standard back button (2026-12-17): every screen opened from the host's menu or table screen, and the phone's
/// SETTINGS, MY CODES, LEADERBOARD and mesh graph, goes back with `BackButton` ("‹ MENU", "Back to the menu"), never a
/// CLOSE button. (A headless `NSHostingView` builds no accessibility tree, so the screens' buttons are read from the
/// screens themselves; the screenshots in the change's report show them in place.)
@MainActor
@Suite(.serialized)
struct BackButtonTests {
    /// System Configuration's back button names where it returns to, presses onClose (and only that), with Escape.
    @Test func theConfigScreensBackButtonCallsOnClose() {
        var closed = 0
        var dismissed = 0
        let screen = ConfigScreen(status: DittoStatus(), back: .raid, onClose: { closed += 1 }, onDismiss: { dismissed += 1 }) {
            ConfigSection(title: "NETWORK") { Text("radios") }
        }
        let button = screen.backButton
        #expect(button.place == .raid)
        #expect(button.place.spoken == "Back to the raid")
        #expect(button.escape)
        button.action()
        #expect(closed == 1)
        #expect(dismissed == 0)
    }

    /// A stats screen (LEADERBOARD, CLAIM, MY CODES) goes back the same way.
    @Test func theStatsScreensBackButtonCallsOnClose() {
        var closed = 0
        let screen = StatsScreen(title: "LEADERBOARD", back: .tournament, onClose: { closed += 1 }) { Text("rows") }
        #expect(screen.backButton.place.title == "TOURNAMENT")
        screen.backButton.action()
        #expect(closed == 1)
    }

    /// The button lays out as a small chevron and word (the "‹ MENU" style), whatever it is offered.
    @Test func theButtonIsCompact() {
        let size = NSHostingController(rootView: BackButton(place: .menu) {}).sizeThatFits(in: CGSize(width: 1000, height: 1000))
        #expect(size.height >= 40 && size.height <= 48, "a 40 pt tap height: \(size)")
        #expect(size.width > 40 && size.width < 160, "\(size)")
    }

    /// No dismiss control in RRNet is a CLOSE button any more (CLOSE THE BOOK, the spellbook's own word, stays).
    @Test func noScreenIsDismissedWithClose() throws {
        let sources = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("RRNet/Sources/RRNet")
        let files = FileManager.default.enumerator(at: sources, includingPropertiesForKeys: nil)?
            .compactMap { $0 as? URL }.filter { $0.pathExtension == "swift" } ?? []
        #expect(files.count > 20, "found the RRNet sources at \(sources.path)")
        var offenders: [String] = []
        for file in files {
            let text = try String(contentsOf: file, encoding: .utf8)
            for (n, line) in text.split(separator: "\n", omittingEmptySubsequences: false).enumerated()
            where line.contains("Button(\"CLOSE\"") || line.contains("accessibilityLabel(\"Close the ") {
                offenders.append("\(file.lastPathComponent):\(n + 1): \(line.trimmingCharacters(in: .whitespaces))")
            }
        }
        #expect(offenders.isEmpty, "\(offenders)")
    }
}
#endif
