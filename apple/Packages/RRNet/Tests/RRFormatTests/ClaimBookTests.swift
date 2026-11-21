import Foundation
import Testing
import RRFormat

/// The phone's own claim codes (kept on the phone; only hashes travel): a fresh code for every run, never reused; kept
/// across a restart mid-run; saved with the player's row when the run starts (so a player who leaves early still has
/// it), finished with that run's results; bot runs use up their code without saving it; one fresh code per Arena
/// match; CLEAR PLAYERS removes them. Kotlin twin: `ClaimBookTest`.
struct ClaimBookTests {
    private func freshDefaults() -> UserDefaults {
        let name = "rr-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        d.removePersistentDomain(forName: name)
        return d
    }

    @discardableResult
    private func start(_ book: ClaimBook, run: String = "run-1", keep: Bool = true) -> LocalClaim? {
        book.startRun(runId: run, keep: keep, hostCode: "HOST", heroId: "hero-1", characterName: "Mira", classId: "mage", portraitId: 3,
                      eventName: "DevCon", tableLabel: "Table 4", atMs: 1_000)
    }

    @discardableResult
    private func finish(_ book: ClaimBook, run: String = "run-1", outcome: String = "won") -> LocalClaim? {
        book.finishRun(runId: run, outcome: outcome, score: 4_200, damage: 900, healing: 15, saves: 1)
    }

    @Test func theNextRunsCodeIsMadeOnceAndSurvivesARestart() {
        let d = freshDefaults()
        let code = ClaimBook(defaults: d).nextCode
        #expect(Stats.ClaimCode.isValid(code))
        #expect(ClaimBook(defaults: d).nextCode == code, "a restarted phone keeps its code (and the host keeps its hash)")
        #expect(ClaimBook(defaults: d).entries.isEmpty, "nothing saved until a run starts")
        start(ClaimBook(defaults: d))
        #expect(ClaimBook(defaults: d).nextCode == code, "restarted mid-run: still the run's code")
    }

    @Test func aRunSavesTheCodeAtTheStartAndTheResultAtTheEnd() {
        let d = freshDefaults()
        let book = ClaimBook(defaults: d)
        let code = book.nextCode
        let started = start(book)
        #expect(started?.code == code)
        #expect(started?.recordId == "run-1")
        #expect(started?.outcome == nil, "left early: the code is there without a result")
        #expect(ClaimCodeHistory.codes(d) == [code])
        start(book) // a reconnect replays the start: still one entry
        #expect(book.entries.count == 1)

        let done = finish(book)
        #expect(done?.outcome == "won")
        #expect(done?.damage == 900)
        #expect(book.entries.count == 1)
        #expect(book.nextCode != code, "the next run gets a fresh code")
        #expect(finish(book, outcome: "lost") == nil, "results twice: nothing more to finish")
    }

    @Test func anotherRunsResultsNeverTouchThisRunsEntry() {
        let book = ClaimBook(defaults: freshDefaults())
        let code = start(book, run: "run-0")?.code
        #expect(finish(book, run: "run-X") == nil, "a different host's results")
        #expect(book.entries.first?.outcome == nil)
        #expect(book.nextCode == code)
    }

    @Test func aCodeFromARunLeftEarlyIsNeverUsedForTheNextRun() {
        let book = ClaimBook(defaults: freshDefaults())
        let left = start(book, run: "run-1")?.code // the phone left run-1 before its results
        #expect(start(book, run: "run-1")?.code == left, "back in the same run: the same code")
        let next = start(book, run: "run-2")
        #expect(next?.code != left, "a new run never reuses the old run's code")
        #expect(book.nextCode == next?.code)
        #expect(book.entries.map(\.recordId) == ["run-1", "run-2"])
    }

    @Test func leavingMidRunMovesToAFreshCode() {
        let book = ClaimBook(defaults: freshDefaults())
        let code = start(book)?.code
        book.leftRun()
        #expect(book.nextCode != code, "the next table's Hello carries a fresh code")
        let again = book.nextCode
        book.leftRun() // leaving a lobby: nothing to move on from
        #expect(book.nextCode == again)
    }

    @Test func aBotRunUsesUpItsCodeWithoutSavingIt() {
        let book = ClaimBook(defaults: freshDefaults())
        let code = book.nextCode
        #expect(start(book, keep: false) == nil, "bots get no code")
        #expect(book.entries.isEmpty)
        // Bot mode off before the boss: the code was the bot run's; it must not come back for the next run.
        #expect(finish(book) == nil)
        #expect(book.nextCode != code)
        let bot2 = book.nextCode
        start(book, run: "run-2", keep: false)
        #expect(start(book, run: "run-3")?.code != bot2, "a run left as a bot: the next run still gets a fresh code")
    }

    @Test func resultsForARunThisPhoneNeverSawStartDoNotRotate() {
        let book = ClaimBook(defaults: freshDefaults())
        let code = book.nextCode
        #expect(finish(book, outcome: "ended") == nil)
        #expect(book.nextCode == code)
    }

    @Test func eachArenaMatchGetsItsOwnCodeAndTheRaidCodeStays() {
        let book = ClaimBook(defaults: freshDefaults())
        let raid = book.nextCode
        let a = book.addArena(matchId: "m1", heroId: "hero-1", characterName: "Mira", classId: "mage", portraitId: 3, eventName: nil,
                              outcome: "win", hpLeft: 40, damage: 120, opponentName: "Bran", atMs: 2_000)
        let b = book.addArena(matchId: "m2", heroId: "hero-1", characterName: "Mira", classId: "mage", portraitId: 3, eventName: nil,
                              outcome: "lose", hpLeft: 0, damage: 60, opponentName: "Bran", atMs: 3_000)
        #expect(a.code != b.code)
        #expect(a.kind == "arena")
        #expect(book.nextCode == raid)
        #expect(book.entries.map(\.code) == [a.code, b.code])
    }

    @Test func clearPlayersRemovesTheCodesAndTheNextCode() {
        let d = freshDefaults()
        let book = ClaimBook(defaults: d)
        let code = book.nextCode
        start(book)
        PlayerReset.clearSaved(d)
        #expect(ClaimCodeHistory.codes(d).isEmpty)
        #expect(d.string(forKey: ClaimBook.nextRunKey) == nil)
        #expect(ClaimBook(defaults: d).nextCode != code, "the next person gets a new code")
    }

    @Test func anEarlyBuildsPlainListStillReads() {
        let d = freshDefaults()
        d.set(["RR-7KQ4-2M", "RR-AAAA-BB"], forKey: ClaimCodeHistory.key)
        #expect(ClaimCodeHistory.codes(d) == ["RR-7KQ4-2M", "RR-AAAA-BB"])
        #expect(ClaimCodeHistory.entries(d).isEmpty)
    }

    // MY CODES shows only the selected hero's codes. Kotlin twin: `LocalClaimsTest` (same vectors).
    private static let history = [
        LocalClaim(code: "RR1", kind: "run", heroId: "hero-a", atMs: 1),
        LocalClaim(code: "RR2", kind: "arena", heroId: "hero-b", atMs: 2),
        LocalClaim(code: "RR3", kind: "run", heroId: "hero-a", atMs: 3),
        LocalClaim(code: "RR4", kind: "run", heroId: "", atMs: 4),
    ]

    @Test func onlyTheSelectedHerosCodesInTheirOrder() {
        #expect(ClaimCodeHistory.forHero(Self.history, "hero-a").map(\.code) == ["RR1", "RR3"])
        #expect(ClaimCodeHistory.forHero(Self.history, "hero-b").map(\.code) == ["RR2"])
    }

    @Test func noHeroSelectedShowsNone() {
        #expect(ClaimCodeHistory.forHero(Self.history, nil).isEmpty)
        #expect(ClaimCodeHistory.forHero(Self.history, "").isEmpty)
    }

    @Test func anUnknownHeroOrACodeWithoutAHeroShowsNone() {
        #expect(ClaimCodeHistory.forHero(Self.history, "hero-z").isEmpty)
        #expect(ClaimCodeHistory.forHero([], "hero-a").isEmpty)
    }
}
