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
}
