import Observation
import Testing
import RRFormat

/// fix4 #1: the host's PVP TOURNAMENT switch stayed locked after a raid. `RaidTableUse` is the observable mirror the
/// switch, OPEN REGISTRATION and the relaunch hold read; a view that drew it during a raid must redraw at BACK TO LOBBY.
struct RaidTableUseTests {
    /// Fires `onChange` the way SwiftUI does: once, for any tracked property the read touched.
    private final class Fired: @unchecked Sendable { var count = 0 }

    private static func track(_ use: RaidTableUse) -> Fired {
        let fired = Fired()
        withObservationTracking { _ = use.inUse } onChange: { fired.count += 1 }
        return fired
    }

    @Test func aViewThatDrewDuringARaidRedrawsWhenTheTableIsBackInTheLobbyAndEmpty() {
        let use = RaidTableUse()
        use.update(roomStarted: true, seated: 1) // a raid is on, one phone seated
        #expect(use.inUse)
        let fired = Self.track(use) // the switch draws, locked
        // END RAID, BACK TO LOBBY: the dropped phone lost its seat, the rules reset.
        use.update(roomStarted: false, seated: 0)
        #expect(fired.count == 1)
        #expect(!use.inUse)
    }

    @Test func theSeatsAreTrackedEvenWhileARoomIsStarted() {
        // The old read (`rules.started || !players.isEmpty`) never touched the seats while a room was started. Here a
        // change to the seats alone redraws a view that drew during the raid.
        let use = RaidTableUse()
        use.update(roomStarted: true, seated: 2)
        let fired = Self.track(use)
        use.update(roomStarted: true, seated: 1)
        #expect(fired.count == 1)
    }

    @Test func theRoomAloneEndingRedrawsToo() {
        let use = RaidTableUse()
        use.update(roomStarted: true, seated: 0)
        let fired = Self.track(use)
        use.update(roomStarted: false, seated: 0)
        #expect(fired.count == 1)
        #expect(!use.inUse)
    }

    @Test func anUnchangedTickRedrawsNothing() {
        let use = RaidTableUse()
        use.update(roomStarted: false, seated: 1)
        let fired = Self.track(use)
        use.update(roomStarted: false, seated: 1) // every game-loop tick mirrors the table
        #expect(fired.count == 0)
        #expect(use.inUse)
    }

    @Test func inUseIsARoomOrASeat() {
        let use = RaidTableUse()
        #expect(!use.inUse)
        use.update(roomStarted: false, seated: 1)
        #expect(use.inUse)
        use.update(roomStarted: true, seated: 0)
        #expect(use.inUse)
        #expect(use.roomStarted)
        #expect(use.seated == 0)
    }
}

/// fix4 #2: a dropped phone's seat showed its peer-key prefix ("pkAocCgkMD…") and the run record carried it. Player-facing
/// text names a seat by its hero name, else its class (`PlayerLabel`), never by a peer key.
struct SeatNameTests {
    static let key = "pkAocCgkMDZ2qgkZ1"
    /// What `TableHost` passes as the fallback: `PlayerLabel`'s class fallback.
    static let rogue = PlayerLabel.name(name: nil, classTitle: "Rogue")

    @Test func aKnownHeroNameIsKeptWhenThePhoneLeavesPresence() {
        let next = SeatName.next(current: "Bot Rogue", known: true, presence: nil, fallback: Self.rogue)
        #expect(next.name == "Bot Rogue")
        #expect(next.known)
        // An empty name in presence counts as none.
        #expect(SeatName.next(current: "Fenn", known: true, presence: "  ", fallback: Self.rogue).name == "Fenn")
    }

    @Test func presenceWinsWhenItHasAName() {
        // Learned after the Hello, or renamed on the phone.
        #expect(SeatName.next(current: Self.rogue, known: false, presence: "Fenn", fallback: Self.rogue) == ("Fenn", true))
        #expect(SeatName.next(current: "Fenn", known: true, presence: "Mira", fallback: Self.rogue) == ("Mira", true))
    }

    @Test func aSeatNeverNamedReadsAsItsClassNeverTheKey() {
        // The host never saw the phone in presence (Hello carries no name): the class, as `PlayerLabel` falls back.
        let seat = SeatName.next(current: "", known: false, presence: nil, fallback: Self.rogue)
        #expect(seat == ("Rogue", false))
        #expect(!seat.name.hasPrefix("pk"))
        // An unnamed seat follows its class while it is unnamed (a class change in the lobby).
        let mage = PlayerLabel.name(name: nil, classTitle: "Mage")
        #expect(SeatName.next(current: seat.name, known: seat.known, presence: nil, fallback: mage) == ("Mage", false))
        // With no class title either, "Hero".
        #expect(SeatName.next(current: "", known: false, presence: nil, fallback: PlayerLabel.name(name: nil, classTitle: nil))
            == ("Hero", false))
    }

    @Test func theDropAndReturnKeepsTheNameThroughout() {
        // Hello before presence knew the name, presence learns it, the phone drops, and comes back. No step is a key.
        var seat = SeatName.next(current: "", known: false, presence: nil, fallback: Self.rogue)
        var seen = [seat.name]
        seat = SeatName.next(current: seat.name, known: seat.known, presence: "Bot Rogue", fallback: Self.rogue)
        seen.append(seat.name)
        seat = SeatName.next(current: seat.name, known: seat.known, presence: nil, fallback: Self.rogue)
        seen.append(seat.name)
        #expect(seat == ("Bot Rogue", true))
        seat = SeatName.next(current: seat.name, known: seat.known, presence: "Bot Rogue", fallback: Self.rogue)
        seen.append(seat.name)
        #expect(seen == ["Rogue", "Bot Rogue", "Bot Rogue", "Bot Rogue"])
        #expect(!seen.contains { $0.hasPrefix(Self.key.prefix(4)) })
    }

    @Test func aNeverNamedSeatThatDropsKeepsItsClassName() {
        // Seated unnamed, then dropped mid-raid: still the class (the record's characterName), not the key.
        let seat = SeatName.next(current: Self.rogue, known: false, presence: nil, fallback: Self.rogue)
        #expect(seat == ("Rogue", false))
    }
}
