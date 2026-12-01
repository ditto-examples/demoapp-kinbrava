import Foundation
import Testing
import RRFormat

/// The PvP Tournament test switches (`RR_TOURNEY`, `RR_TOURNEY_BOTS`): pure, so a test pins each value a tester can type.
struct TourneySwitchTests {
    static let classes = ["warrior", "mage", "cleric", "rogue"]

    // MARK: RR_TOURNEY (host)

    @Test func hostTakesTheExactFormatWordsOnly() {
        #expect(TourneySwitch.host("1v1") == .oneVOne)
        #expect(TourneySwitch.host("2v2") == .twoVTwo)
        #expect(TourneySwitch.host("2V2") == nil)
        #expect(TourneySwitch.host(" 1v1") == nil)
        #expect(TourneySwitch.host("register") == nil)
        #expect(TourneySwitch.host("cancel") == .cancel)
        #expect(TourneySwitch.host("Cancel") == nil)
        #expect(TourneySwitch.host("cancel ") == nil)
        #expect(TourneySwitch.host("") == nil)
        #expect(TourneySwitch.host(nil) == nil)
    }

    @Test func removalsAreTrimmedIdsInOrderEachOnce() {
        #expect(TourneySwitch.removals("bot-ABCD-1") == ["bot-ABCD-1"])
        #expect(TourneySwitch.removals(" bot-ABCD-2 , bot-ABCD-1,,bot-ABCD-2 ") == ["bot-ABCD-2", "bot-ABCD-1"])
        #expect(TourneySwitch.removals(",, ") == [])
        #expect(TourneySwitch.removals("") == [])
        #expect(TourneySwitch.removals(nil) == [])
    }

    // MARK: RR_TOURNEY (phone)

    @Test func phoneReadsTheFourActionsAndUpperCasesAJoinCode() {
        #expect(TourneySwitch.phone("register") == .register)
        #expect(TourneySwitch.phone("create") == .create)
        #expect(TourneySwitch.phone("solo") == .solo)
        #expect(TourneySwitch.phone("join:khat") == .join("KHAT"))
        #expect(TourneySwitch.phone("join:KhAt") == .join("KHAT"))
        // The code itself is checked by the shared rule (Registration.joinCheck), not here.
        #expect(TourneySwitch.phone("join:ab cd") == .join("AB CD"))
    }

    @Test func phoneTrimsUnicodeSpacesButNotNewlines() {
        // CharacterSet.whitespaces: tab and every Unicode space separator (NBSP, em space), never a newline.
        // Android twin: TournamentSwitchTest (same vectors).
        #expect(TourneySwitch.phone("join:\u{00A0}\tkhat\u{2003}") == .join("KHAT"))
        #expect(TourneySwitch.phone("join:khat\n") == .join("KHAT\n"))
        #expect(TourneySwitch.phone("join:\u{00A0}") == nil)
    }

    @Test func phoneRejectsAnEmptyCodeAndUnknownWords() {
        #expect(TourneySwitch.phone("join:") == nil)
        #expect(TourneySwitch.phone("join:   ") == nil)
        #expect(TourneySwitch.phone("join") == nil)
        #expect(TourneySwitch.phone("1v1") == nil)
        #expect(TourneySwitch.phone("Register") == nil)
        #expect(TourneySwitch.phone("") == nil)
        #expect(TourneySwitch.phone(nil) == nil)
    }

    // MARK: RR_TOURNEY_BOTS

    @Test func aNumberGivesThatManySolosInClassOrder() {
        #expect(TourneySwitch.bots("3", classes: Self.classes) == [
            .init(classes: ["warrior"], team: false), .init(classes: ["mage"], team: false), .init(classes: ["cleric"], team: false),
        ])
        // Past the last class it starts again.
        #expect(TourneySwitch.bots("5", classes: Self.classes).map(\.classes) == [["warrior"], ["mage"], ["cleric"], ["rogue"], ["warrior"]])
    }

    @Test func aListGivesSolosAndPrebuiltTeamsAndDropsUnknownClasses() {
        #expect(TourneySwitch.bots("warrior+mage,cleric,dragon", classes: Self.classes) == [
            TourneySwitch.BotSpec(classes: ["warrior", "mage"], team: true),
            TourneySwitch.BotSpec(classes: ["cleric"], team: false),
        ])
        #expect(TourneySwitch.bots(" Rogue + rogue , mage ", classes: Self.classes) == [
            .init(classes: ["rogue", "rogue"], team: true), .init(classes: ["mage"], team: false),
        ])
        // A team with an unknown member keeps the known one as a solo; more than two members is not a team.
        #expect(TourneySwitch.bots("warrior+dragon", classes: Self.classes) == [.init(classes: ["warrior"], team: false)])
        #expect(TourneySwitch.bots("warrior+mage+cleric,rogue", classes: Self.classes) == [.init(classes: ["rogue"], team: false)])
    }

    @Test func nothingToWriteGivesNoBots() {
        #expect(TourneySwitch.bots("0", classes: Self.classes) == [])
        #expect(TourneySwitch.bots("-2", classes: Self.classes) == [])
        #expect(TourneySwitch.bots("", classes: Self.classes) == [])
        #expect(TourneySwitch.bots(nil, classes: Self.classes) == [])
        #expect(TourneySwitch.bots("3", classes: []) == [])
        #expect(TourneySwitch.bots(",,", classes: Self.classes) == [])
    }

    // MARK: RR_TOURNEY_START / RR_TOURNEY_ADVANCE (host, phase 3)

    @Test func advanceTakesACountOrAllWithAnOptionalBotsWin() {
        #expect(TourneySwitch.advance("2") == TourneySwitch.Advance(count: 2, botsWin: false))
        #expect(TourneySwitch.advance("all") == TourneySwitch.Advance(count: -1, botsWin: false))
        #expect(TourneySwitch.advance("1:bots") == TourneySwitch.Advance(count: 1, botsWin: true))
        #expect(TourneySwitch.advance("all:bots") == TourneySwitch.Advance(count: -1, botsWin: true))
        #expect(TourneySwitch.advance("0") == nil)
        #expect(TourneySwitch.advance("-1") == nil)
        #expect(TourneySwitch.advance("x") == nil)
        #expect(TourneySwitch.advance("2:x") == nil)
        #expect(TourneySwitch.advance("") == nil)
        #expect(TourneySwitch.advance(nil) == nil)
    }

    @Test func startIsOnlyTheWordOne() {
        #expect(TourneySwitch.start("1"))
        #expect(!TourneySwitch.start("0"))
        #expect(!TourneySwitch.start("yes"))
        #expect(!TourneySwitch.start(""))
        #expect(!TourneySwitch.start(nil))
    }

    @Test func aNumberIsCappedSoATypoCannotFloodTheMesh() {
        #expect(TourneySwitch.bots("1000", classes: Self.classes).count == TourneySwitch.maxBots)
        #expect(TourneySwitch.maxBots > 32) // room to test the waiting list past the 32 limit
    }

    // MARK: RR_TOURNEY_PLAY (host, phase 4)

    @Test func playAutoParses() {
        #expect(TourneySwitch.play("auto"))
        #expect(!TourneySwitch.play("Auto"))
        #expect(!TourneySwitch.play("auto "))
        #expect(!TourneySwitch.play("1"))
        #expect(!TourneySwitch.play(""))
        #expect(!TourneySwitch.play(nil))
    }

    // MARK: RR_TOURNEY_WATCH_CAP (host, phase 5)

    @Test func watchCapParses() {
        #expect(TourneySwitch.watchCap("6") == 6)
        #expect(TourneySwitch.watchCap("0") == 0)
        #expect(TourneySwitch.watchCap("40") == 40)
        #expect(TourneySwitch.watchCap("41") == nil)
        #expect(TourneySwitch.watchCap("-1") == nil)
        #expect(TourneySwitch.watchCap("x") == nil)
        #expect(TourneySwitch.watchCap("") == nil)
        #expect(TourneySwitch.watchCap(nil) == nil)
    }

    // MARK: RR_TOURNEY_WATCH (phone, phase 5)

    /// `RR_TOURNEY_WATCH=1`: press WATCH whenever it shows. Only the exact word `1`. Kotlin twin: `--ez tourneyWatch true`.
    @Test func watchParses() {
        #expect(TourneySwitch.watch("1"))
        #expect(!TourneySwitch.watch("0"))
        #expect(!TourneySwitch.watch("true"))
        #expect(!TourneySwitch.watch(" 1"))
        #expect(!TourneySwitch.watch(""))
        #expect(!TourneySwitch.watch(nil))
    }

    /// Task 8 Bug 2: `RR_TOURNEY_START` in the same launch as `RR_TOURNEY_REMOVE` presses START only once every removed
    /// entry is gone from this device's board (its write landed and the document shows it), not with the stale list.
    @Test func startWaitsUntilTheRemovedEntriesAreGone() {
        #expect(TourneySwitch.removalsLanded(["bot-AB-1"], listed: ["p1", "bot-AB-2"]))
        #expect(!TourneySwitch.removalsLanded(["bot-AB-1"], listed: ["p1", "bot-AB-1"]))
        #expect(!TourneySwitch.removalsLanded(["a", "b"], listed: ["b"]))
        #expect(TourneySwitch.removalsLanded([], listed: ["p1"]))
    }
    // Phase 6 (plan Decision 9): the host's lab presses.

    @Test func noShowSwitchRange() {
        #expect(TourneySwitch.noShowMs("5") == 5_000)
        #expect(TourneySwitch.noShowMs("30") == 30_000)
        #expect(TourneySwitch.noShowMs("600") == 600_000)
        for bad in ["4", "601", "0", "-5", "abc", "", " 30", "30s"] { #expect(TourneySwitch.noShowMs(bad) == nil, "\(bad)") }
        #expect(TourneySwitch.noShowMs(nil) == nil)
    }

    @Test func forfeitSwitchAutoOnly() {
        #expect(TourneySwitch.forfeit("auto"))
        for bad in ["AUTO", "1", "true", "", " auto"] { #expect(!TourneySwitch.forfeit(bad), "\(bad)") }
        #expect(!TourneySwitch.forfeit(nil))
    }

    @Test func restartSwitchSeconds() {
        #expect(TourneySwitch.restartMs("1") == 1_000)
        #expect(TourneySwitch.restartMs("20") == 20_000)
        #expect(TourneySwitch.restartMs("600") == 600_000)
        for bad in ["0", "-1", "601", "x", "", "2.5"] { #expect(TourneySwitch.restartMs(bad) == nil, "\(bad)") }
        #expect(TourneySwitch.restartMs(nil) == nil)
    }

    @Test func correctSwitchParses() {
        #expect(TourneySwitch.correct("r1m0:a") == TourneySwitch.Correct(matchID: "r1m0", winnerSlot: 0))
        #expect(TourneySwitch.correct("r2m1:b") == TourneySwitch.Correct(matchID: "r2m1", winnerSlot: 1))
        #expect(TourneySwitch.correct("r3m0:again") == TourneySwitch.Correct(matchID: "r3m0", winnerSlot: nil))
        for bad in ["r1m0", ":a", "r1m0:", "r1m0:c", "r1m0:A", "r1 m0:a", "r1m0:a:b"] {
            #expect(TourneySwitch.correct(bad) == nil, "\(bad)")
        }
        #expect(TourneySwitch.correct(nil) == nil)
    }

    // Phase 6, Task 6 (the leftovers wave).

    /// `RR_TOURNEY_SLOW_WRITES=<ms>`: 0…30000 whole ms; anything else is nil (logged and ignored by the host).
    @Test func slowWritesSwitchRange() {
        #expect(TourneySwitch.slowWritesMs("0") == 0)
        #expect(TourneySwitch.slowWritesMs("4000") == 4_000)
        #expect(TourneySwitch.slowWritesMs("16000") == 16_000)
        #expect(TourneySwitch.slowWritesMs("30000") == 30_000)
        for bad in ["30001", "-1", "4s", "", " 4000", "4.5", "abc", "999999999999999999999"] {
            #expect(TourneySwitch.slowWritesMs(bad) == nil, "\(bad)")
        }
        #expect(TourneySwitch.slowWritesMs(nil) == nil)
    }

    /// `RR_TOURNEY_BOTS` names (Decision 10): the Raid's names in turn, then numbered, so no two bots in one tournament
    /// share a name ("Now playing: Bot Bran against Bot Bran" was seen with 11 bots).
    @Test func testBotNamesAreUniqueInOneTournament() {
        let names = ["Mira", "Bran", "Tess", "Orrin", "Juno", "Kael", "Wren", "Pip"]
        #expect(TourneySwitch.botName(1, names: names) == "Bot Mira")
        #expect(TourneySwitch.botName(8, names: names) == "Bot Pip")
        #expect(TourneySwitch.botName(9, names: names) == "Bot Mira 2")
        #expect(TourneySwitch.botName(10, names: names) == "Bot Bran 2")
        #expect(TourneySwitch.botName(17, names: names) == "Bot Mira 3")
        let all = (1...TourneySwitch.maxBots).map { TourneySwitch.botName($0, names: names) }
        #expect(Set(all).count == all.count)
        #expect(TourneySwitch.botName(3, names: []) == "Bot 3")
        let one = (1...5).map { TourneySwitch.botName($0, names: ["Mira"]) }
        #expect(one == ["Bot Mira", "Bot Mira 2", "Bot Mira 3", "Bot Mira 4", "Bot Mira 5"])
    }
}
