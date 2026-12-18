#if os(macOS)
import AppKit
import RRFormat
import SwiftUI
import Testing
@testable import RRNet

/// One standard back button (2026-12-17): every screen opened from the host's menu or table screen, and the phone's
/// SETTINGS, MY CODES, LEADERBOARD and mesh graph, goes back with `BackButton` ("‹ MENU", "Back to the menu"), never a
/// CLOSE button. (A headless `NSHostingView` builds no accessibility tree, so the screens' buttons are read from the
/// screens themselves and pressed through `pressed`, the closure their body runs; `Tap.play` is spied on.)
@MainActor
@Suite(.serialized)
struct BackButtonTests {
    /// Runs `body` with `Tap.play` replaced by a spy that logs each cue into `log`.
    private func withSpy(_ log: Box, _ body: () -> Void) {
        let saved = Tap.play
        defer { Tap.play = saved }
        Tap.play = { log.items.append($0) }
        body()
    }

    final class Box { var items: [String] = [] }

    /// What a tap runs: the `ui.back` cue, then the action (`BackButton.pressed`, which its body uses).
    @Test func aPressPlaysTheBackCueThenActs() {
        let log = Box()
        withSpy(log) { BackButton(place: .menu) { log.items.append("close") }.pressed() }
        #expect(log.items == ["ui.back", "close"])
    }

    /// System Configuration's back button names its place, has Escape, and its press closes the screen.
    @Test func theConfigScreensBackButtonCallsOnClose() {
        let log = Box()
        let screen = ConfigScreen(status: DittoStatus(), back: .raid, onClose: { log.items.append("close") }, onDismiss: {}) {
            ConfigSection(title: "NETWORK") { Text("radios") }
        }
        let button = screen.backButton
        #expect(button.place == .raid)
        #expect(button.place.spoken == "Back to the raid")
        #expect(button.escape)
        withSpy(log) { button.pressed() }
        #expect(log.items == ["ui.back", "close"])
    }

    /// A stats screen (LEADERBOARD, CLAIM, MY CODES) goes back the same way.
    @Test func theStatsScreensBackButtonCallsOnClose() {
        let log = Box()
        let screen = StatsScreen(title: "LEADERBOARD", back: .tournament, onClose: { log.items.append("close") }) { Text("rows") }
        #expect(screen.backButton.place.title == "TOURNAMENT")
        withSpy(log) { screen.backButton.pressed() }
        #expect(log.items == ["ui.back", "close"])
    }

    /// The phone's SETTINGS hands its screen the apply-then-close press: the back button closes the sheet.
    @Test func thePhoneSettingsBackClosesTheSheet() {
        var closed = 0
        let sheet = PlayerConfigSheet(client: TableClient(), status: DittoStatus(), peer: nil, peerRole: "Host", onStartBot: { _ in },
                                      onClearPlayers: {}, onOpenMesh: {}, onOpenCodes: {}, onOpenLeaderboard: {}, back: .lobby,
                                      onClose: { closed += 1 })
        sheet.backPressed()
        #expect(closed == 1)
    }

    /// The way out of System Configuration (both sheets): the back button applies the radios and the event, then
    /// closes; the disappearance that follows doesn't apply them again; a sheet dragged away applies them once.
    @Test func leavingSettingsAppliesOnceThenCloses() {
        var log: [String] = []
        let exit = ConfigExit()
        exit.back(apply: { log.append("apply") }, close: { log.append("close") })
        exit.dismissed(apply: { log.append("apply") })
        #expect(log == ["apply", "close"])

        log = []
        let dragged = ConfigExit()
        dragged.dismissed(apply: { log.append("apply") })
        dragged.dismissed(apply: { log.append("apply") })
        #expect(log == ["apply"])
    }

    /// The spellbook leaves with the standard back button: "‹ LOBBY" by default (the hero shelf), the place given otherwise.
    @Test func theSpellbookGoesBackWithTheBackButton() {
        let log = Box()
        let book = SpellbookView(roster: CharacterRoster(), catalog: nil, editing: nil) { log.items.append("close") }
        #expect(book.backButton.place == .lobby)
        withSpy(log) { book.backButton.pressed() }
        #expect(log.items == ["ui.back", "close"])
        #expect(SpellbookView(roster: CharacterRoster(), catalog: nil, editing: nil, back: .menu) {}.backButton.place.title == "MENU")
    }

    /// The button lays out as a small chevron and word (the "‹ MENU" style), whatever it is offered.
    @Test func theButtonIsCompact() {
        let size = NSHostingController(rootView: BackButton(place: .menu) {}).sizeThatFits(in: CGSize(width: 1000, height: 1000))
        #expect(size.height >= 40 && size.height <= 48, "a 40 pt tap height: \(size)")
        #expect(size.width > 40 && size.width < 160, "\(size)")
    }

    /// No dismiss control in RRNet is a CLOSE button any more, the spellbook's old CLOSE THE BOOK included.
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
            where line.contains("Button(\"CLOSE\"") || line.contains("\"CLOSE THE BOOK\"") || line.contains("accessibilityLabel(\"Close the ") {
                offenders.append("\(file.lastPathComponent):\(n + 1): \(line.trimmingCharacters(in: .whitespaces))")
            }
        }
        #expect(offenders.isEmpty, "\(offenders)")
    }
}
#endif
