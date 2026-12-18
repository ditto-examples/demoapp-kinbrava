import RRSfx
import Testing

@testable import RRFormat

/// SoundDirector: the shared C++ rrsfx::Director through the C header (include/rrsfx.h).
struct SoundDirectorTests {
    @Test func menuThenArenaCrossfades() {
        let d = SoundDirector()
        d.music(.menu, now: 0)
        d.tick(now: 1500)
        let first = d.drain()
        #expect(first.first?.op == .start)
        #expect(first.first?.cueID == "music.menu")
        #expect(first.first?.loop == true)
        let menuVoice = first.first?.voice ?? -1
        d.music(.arena, now: 2000)
        let second = d.drain()
        #expect(second.count == 1)
        #expect(second.first?.op == .start)
        #expect(second.first?.cueID == "music.arena")
        #expect(d.busy)
        d.tick(now: 3500)
        let third = d.drain()
        #expect(third.contains { $0.op == .stop && $0.voice == menuVoice && $0.cueID == nil })
        #expect(!d.busy)
    }

    @Test func unknownCueDoesNothing() {
        let d = SoundDirector()
        d.cue("ui.nope", now: 0)
        #expect(d.drain().isEmpty)
        d.cue("ui.tap", now: 0)
        #expect(d.drain().map(\.cueID) == ["ui.tap"])
    }

    @Test func cueIDsAreTheCatalog() {
        let ids = SoundDirector.cueIDs
        #expect(ids.count == 51)
        var c = rrsfx_cue()
        #expect(rrsfx_cue_at(0, &c))
        #expect(ids.first == String(cString: c.id))
        #expect(rrsfx_cue_at(50, &c))
        #expect(ids.last == String(cString: c.id))
    }

    @Test func musicChoiceRaidKeepsWing() {
        let c = MusicChoice.raid("crypt")
        #expect(c.context == RRSFX_MUSIC_RAID_WING)
        #expect(c.wing == "crypt")
        #expect(MusicChoice.menu.context == RRSFX_MUSIC_MENU && MusicChoice.menu.wing == nil)
        #expect(MusicChoice.champion.context == RRSFX_MUSIC_CHAMPION)
        let d = SoundDirector()
        d.music(c, now: 0)
        #expect(d.drain().first?.cueID == "music.wing.crypt")
    }

    @Test func settingsOffStopsAll() {
        let d = SoundDirector()
        d.music(.menu, now: 0)
        _ = d.drain()
        d.settings(master: 80, music: 60, effects: 80, on: false, now: 10)
        #expect(d.drain().map(\.op) == [.stopAll])
    }
}
