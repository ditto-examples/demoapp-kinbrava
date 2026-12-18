import Testing
import RRSfx

/// cpp/sfx reaches Swift through its C header only (include/rrsfx.h; no Swift C++ interop), as the RRSfx target.
struct SfxCatalogTests {
    @Test func theCatalogIsThereThroughTheCHeader() {
        #expect(rrsfx_cue_count() == 51)
        #expect(rrsfx_cue_index("music.arena") >= 0)
        #expect(rrsfx_cue_index("nope") == -1)
        var cue = rrsfx_cue()
        #expect(rrsfx_cue_at(rrsfx_music_for(RRSFX_MUSIC_RAID_WING, "crypt"), &cue))
        #expect(String(cString: cue.id) == "music.wing.crypt")
    }
}
