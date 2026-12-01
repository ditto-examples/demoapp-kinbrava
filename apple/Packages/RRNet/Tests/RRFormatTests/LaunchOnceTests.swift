import Testing
import RRFormat

/// The apps' launch work (open Ditto, start the table, seat `RR_HOST_BOTS`, the launch switches) runs once per
/// process, however many windows a Mac restores or opens. Hardware run 2: two restored host windows seated the two
/// asked-for bots twice (4 seats) and opened a second Ditto on the locked store.
@MainActor
struct LaunchOnceTests {
    @Test func onlyTheFirstClaimRuns() {
        let once = LaunchOnce()
        #expect(!once.claimed)
        #expect(once.claim())
        #expect(once.claimed)
        #expect(!once.claim())
        #expect(!once.claim())
    }

    @Test func hostBotsAreSeatedOnceForManyWindows() {
        let once = LaunchOnce()
        var seated: [String] = []
        for _ in 0..<3 { // three windows' .task, as a restored Mac session runs them
            guard once.claim() else { continue }
            for spec in HostBotSpec.parse("warrior:good,mage:good") { seated.append(spec.classID) }
        }
        #expect(seated == ["warrior", "mage"])
    }

    @Test func hostBotSpecsParse() {
        #expect(HostBotSpec.parse(nil).isEmpty)
        #expect(HostBotSpec.parse("").isEmpty)
        #expect(HostBotSpec.parse("warrior:good,cleric:expert") == [
            HostBotSpec(classID: "warrior", level: "good"), HostBotSpec(classID: "cleric", level: "expert"),
        ])
        // No level: the caller picks its default (Good). Blanks and stray commas are skipped.
        #expect(HostBotSpec.parse(" rogue , ,mage:") == [
            HostBotSpec(classID: "rogue", level: nil), HostBotSpec(classID: "mage", level: nil),
        ])
    }
}
