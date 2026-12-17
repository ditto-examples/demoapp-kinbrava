import Testing
import RRFormat

/// A button click plays when the button's action runs (a release), never when the wrapper is made.
@Suite(.serialized) struct TapSoundTests {
    @Test func tapPlaysOnceThenActs() {
        var log: [String] = []
        let saved = Tap.play
        defer { Tap.play = saved }
        Tap.play = { log.append("play \($0)") }
        let wrapped = Tap.sound { log.append("action") }
        #expect(log.isEmpty)
        wrapped()
        #expect(log == ["play ui.tap", "action"])
    }

    /// A back button plays `ui.back` (the phone's back arrow already did; `BackButton` everywhere since 2026-12-17).
    @Test func backPlaysTheBackCueThenActs() {
        var log: [String] = []
        let saved = Tap.play
        defer { Tap.play = saved }
        Tap.play = { log.append("play \($0)") }
        let wrapped = Tap.back { log.append("action") }
        #expect(log.isEmpty)
        wrapped()
        #expect(log == ["play ui.back", "action"])
    }
}
