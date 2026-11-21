import Testing
import RRFormat

/// The host's per-seat run record state: bot mode is sticky for the run, the hero id is frozen at the start, a Hello
/// without a hash (still hashing) never clears one, and a bot row has no code.
struct RunSeatStateTests {
    @Test func aSeatThatWasABotAtAnyPointInTheRunIsABotRow() {
        var s = RunSeatState()
        s.hello(heroID: "h", codeHash: "", botMode: true, fallbackID: "p", runStarted: false)
        s.runStarted()
        s.hello(heroID: "h", codeHash: "hash-1", botMode: false, fallbackID: "p", runStarted: true) // bot mode off before the boss
        #expect(s.isBotRow)
        #expect(s.recordHash == nil, "a bot row never has a code")
        s.backToLobby()
        #expect(!s.isBotRow, "the next run starts clean")
        #expect(s.recordHash == "hash-1")
    }

    @Test func turningBotModeOnMidRunAlsoMakesABotRow() {
        var s = RunSeatState()
        s.hello(heroID: "h", codeHash: "hash-1", botMode: false, fallbackID: "p", runStarted: false)
        s.runStarted()
        s.hello(heroID: "h", codeHash: "", botMode: true, fallbackID: "p", runStarted: true)
        s.hello(heroID: "h", codeHash: "hash-1", botMode: false, fallbackID: "p", runStarted: true)
        #expect(s.isBotRow)
    }

    @Test func theHeroIdIsFrozenOnceTheRunStarted() {
        var s = RunSeatState()
        s.hello(heroID: "", codeHash: "", botMode: false, fallbackID: "p", runStarted: false)
        #expect(s.heroID == "p", "an older phone: its player id")
        s.hello(heroID: "h1", codeHash: "", botMode: false, fallbackID: "p", runStarted: false)
        #expect(s.heroID == "h1", "the lobby follows the hero")
        s.runStarted()
        s.hello(heroID: "h2", codeHash: "", botMode: false, fallbackID: "p", runStarted: true)
        #expect(s.heroID == "h1", "no ghost row: the run keeps its hero")
    }

    @Test func aHelloWithoutAHashNeverClearsOne() {
        var s = RunSeatState()
        s.hello(heroID: "h", codeHash: "hash-1", botMode: false, fallbackID: "p", runStarted: false)
        s.hello(heroID: "h", codeHash: "", botMode: false, fallbackID: "p", runStarted: false) // still hashing a new code
        #expect(s.recordHash == "hash-1")
        s.hello(heroID: "h", codeHash: "hash-2", botMode: false, fallbackID: "p", runStarted: true)
        #expect(s.recordHash == "hash-2", "the phone moved to a fresh code: the latest wins")
    }
}
