import Foundation
import Testing
import RRFormat

/// The animated monster description (installed by tools/art/install_art.py) and its player.
/// Kotlin twin: `MonsterAnimationTest` in android/net (same vectors).
struct MonsterAnimationTests {
    static let json = """
    {"monster": 362, "canvas": 256, "displayUnits": 220,
     "idle": {"sheet": "monster_362_idle.png", "columns": 3, "crop": [85, 5, 83, 247],
              "frames": [[0, 3250], [1, 83], [2, 84], [1, 83]]},
     "clips": [
      {"id": "karate_chop", "ability": 708, "sheet": "monster_362_karate_chop.png", "columns": 5, "frameCount": 25, "fps": 12,
       "crop": [78, 5, 104, 247], "mode": "warp", "start": 0, "hit": 6, "loopFrom": -1, "beats": []},
      {"id": "always_rock", "ability": 709, "sheet": "monster_362_always_rock.png", "columns": 5, "frameCount": 34, "fps": 12,
       "crop": [84, 3, 90, 249], "mode": "warp", "start": 0, "hit": 20, "loopFrom": -1, "beats": [0, 7, 12]},
      {"id": "executive_recovery", "ability": 711, "sheet": "monster_362_executive_recovery.png", "columns": 5, "frameCount": 25,
       "fps": 12, "crop": [59, 5, 140, 247], "mode": "loop", "start": 9, "hit": 17, "loopFrom": 10, "beats": [], "later": true}
     ], "unknownKey": 1}
    """
    static let anim = MonsterAnimation.parse(Data(json.utf8))!
    var anim: MonsterAnimation { Self.anim }
    var chop: MonsterAnimation.Clip { anim.clip(ability: 708)! }
    var rock: MonsterAnimation.Clip { anim.clip(ability: 709)! }
    var heal: MonsterAnimation.Clip { anim.clip(ability: 711)! }

    @Test func parsesTheDescription() {
        #expect(anim.monster == 362)
        #expect(anim.canvas == 256)
        #expect(anim.displayUnits == 220)
        #expect(anim.idle.sheet == "monster_362_idle.png")
        #expect(anim.idle.crop == .init(85, 5, 83, 247))
        #expect(anim.idle.cycleMs == 3500)
        #expect(anim.clips.count == 3)
        #expect(rock.id == "always_rock")
        #expect(rock.frameCount == 34)
        #expect(rock.beats == [0, 7, 12])
        #expect(heal.mode == .loop)
        #expect(anim.clip(ability: 0) == nil)
        #expect(anim.clip(ability: 710) == nil)
    }

    @Test func aBrokenOrEmptyDescriptionIsNil() {
        #expect(MonsterAnimation.parse(Data("not json".utf8)) == nil)
        #expect(MonsterAnimation.parse(Data("{}".utf8)) == nil)
        let empty = #"{"monster": 1, "canvas": 256, "displayUnits": 220, "idle": {"sheet": "a", "columns": 1, "crop": [0,0,1,1], "frames": []}, "clips": []}"#
        #expect(MonsterAnimation.parse(Data(empty.utf8)) == nil)
    }

    @Test func cellsAreLaidOutRowMajorFiveWide() {
        #expect(chop.cell(0) == .init(0, 0, 104, 247))
        #expect(chop.cell(4) == .init(104 * 4, 0, 104, 247))
        #expect(chop.cell(11) == .init(104, 247 * 2, 104, 247))
        #expect(anim.idle.cell(2) == .init(83 * 2, 0, 83, 247))
    }

    @Test func idleBlinksOpenHalfClosedHalf() {
        let at: [Int64] = [0, 3249, 3250, 3332, 3333, 3416, 3417, 3499, 3500, 3500 * 7 + 3300]
        #expect(at.map { anim.idle.cellAt($0) } == [0, 0, 1, 1, 2, 2, 1, 1, 0, 1])
    }

    @Test func aWarpClipLandsItsHitFrameWhenTheWindupEnds() {
        #expect(chop.windupFrame(elapsedMs: 0, windupMs: 2600, beatStartsMs: []) == 0)
        #expect(chop.windupFrame(elapsedMs: 1300, windupMs: 2600, beatStartsMs: []) == 3)
        #expect(chop.windupFrame(elapsedMs: 2600, windupMs: 2600, beatStartsMs: []) == 6)
        #expect(chop.windupFrame(elapsedMs: 9999, windupMs: 2600, beatStartsMs: []) == 6)
        #expect(chop.windupFrame(elapsedMs: 2500, windupMs: 2500, beatStartsMs: []) == 6)
    }

    @Test func alwaysRocksCountsStartOnTheirBeats() {
        let beats: [Int64] = [0, 1200, 2400]
        #expect([0, 600, 1200, 1800, 2400, 3000, 3600].map { rock.windupFrame(elapsedMs: $0, windupMs: 3600, beatStartsMs: beats) }
                == [0, 3, 7, 9, 12, 16, 20])
        let phaseTwo: [Int64] = [0, 1020, 2040]
        #expect([1020, 2040, 3060].map { rock.windupFrame(elapsedMs: $0, windupMs: 3060, beatStartsMs: phaseTwo) } == [7, 12, 20])
        #expect(rock.windupFrame(elapsedMs: 1800, windupMs: 3600, beatStartsMs: [0, 1800]) == 10)
    }

    @Test func aLoopClipRepeatsItsLoopUntilItLands() {
        #expect(heal.windupFrame(elapsedMs: 0, windupMs: 4500, beatStartsMs: []) == 9)
        #expect(heal.windupFrame(elapsedMs: 8 * 1000 / 12 + 1, windupMs: 4500, beatStartsMs: []) == 17)
        #expect(heal.windupFrame(elapsedMs: 9 * 1000 / 12 + 1, windupMs: 4500, beatStartsMs: []) == 10)
        #expect(heal.windupFrame(elapsedMs: 1000, windupMs: 4500, beatStartsMs: []) == 13)
    }

    @Test func afterTheHitTheRestPlaysAtItsFrameRateThenEnds() {
        #expect(chop.releaseFrame(msSinceLanding: 0) == 6)
        #expect(chop.releaseFrame(msSinceLanding: 84) == 7)
        #expect(chop.releaseFrame(msSinceLanding: 1000) == 18)
        #expect(chop.releaseFrame(msSinceLanding: 1500) == 24)
        #expect(chop.releaseFrame(msSinceLanding: 1600) == -1)
        #expect(heal.releaseFrame(msSinceLanding: 0) == 17)
        #expect(heal.releaseFrame(msSinceLanding: 700) == -1)
    }

    // The player: State observations in, one pose per frame out.

    private func p(_ clip: Int, _ cell: Int) -> MonsterAnimator.Pose { .init(clip: clip, cell: cell) }

    @Test func idleWithoutAnAbility() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 1000)
        #expect(a.pose(at: 1000) == p(-1, 0))
        #expect(a.pose(at: 3350) == p(-1, 2))
    }

    @Test func aTelegraphPlaysItsClipAndTheLandingPlaysTheRestThenIdle() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 0)
        #expect(a.pose(at: 0) == p(0, 0))
        #expect(a.pose(at: 1300) == p(0, 3))
        #expect(a.pose(at: 2700) == p(0, 6))
        a.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 2700)
        #expect(a.pose(at: 2700) == p(0, 7))
        #expect(a.pose(at: 3600) == p(0, 18))
        #expect(a.pose(at: 4200).clip == -1)
        #expect(a.pose(at: 4300).clip == -1)
    }

    @Test func aPhoneJoiningMidWindupSeeksTheClip() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 708, msLeft: 1300, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 50_000)
        #expect(a.pose(at: 50_000) == p(0, 3))
    }

    @Test func aFreezePausesTheClip() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 0)
        a.observe(ability: 708, msLeft: 1300, windupMs: 2600, frozen: true, beatStartsMs: [], atMs: 1300)
        #expect(a.pose(at: 1300) == p(0, 3))
        #expect(a.pose(at: 2900) == p(0, 3))
    }

    @Test func anInterruptCutsBackToTheIdle() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 709, msLeft: 3600, windupMs: 3600, frozen: false, beatStartsMs: [0, 1200, 2400], atMs: 0)
        #expect(a.pose(at: 1200) == p(1, 7))
        a.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 1300)
        #expect(a.pose(at: 1300).clip == -1)
    }

    @Test func aNewTelegraphOfTheSameMoveRestartsTheClip() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 0)
        a.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 9000)
        #expect(a.pose(at: 9000) == p(0, 0))
    }

    @Test func anUnknownAbilityPlaysTheIdle() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 706, msLeft: 3000, windupMs: 3000, frozen: false, beatStartsMs: [], atMs: 0)
        #expect(a.pose(at: 100).clip == -1)
    }

    @Test func theRecoveryLoopsWhileItWindsUp() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 711, msLeft: 4500, windupMs: 4500, frozen: false, beatStartsMs: [], atMs: 0)
        #expect(a.pose(at: 0) == p(2, 9))
        #expect((10...17).contains(a.pose(at: 3000).cell))
        a.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 4550)
        #expect(a.pose(at: 4550) == p(2, 17))
        #expect(a.pose(at: 5200).clip == -1)
    }

    @Test func peekGivesThePoseWithoutChangingAnything() {
        let a = MonsterAnimator(anim)
        a.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 0)
        a.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 2700)
        for t: Int64 in [2700, 3600, 4200, 5000] { #expect(a.peek(at: t) == a.pose(at: t)) }
        // Peeking far past the clip's end leaves it to `pose` to forget; an earlier time still gives the clip.
        let b = MonsterAnimator(anim)
        b.observe(ability: 708, msLeft: 2600, windupMs: 2600, frozen: false, beatStartsMs: [], atMs: 0)
        b.observe(ability: 0, msLeft: 0, windupMs: 0, frozen: false, beatStartsMs: [], atMs: 2700)
        #expect(b.peek(at: 9000).clip == -1)
        #expect(b.peek(at: 3600) == p(0, 18))
    }

    /// The installed description parses and names every clip of the art handoff (run after tools/art/install_art.py).
    @Test func theInstalledDescriptionParses() throws {
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../Sources/RRNet/Resources/Animations/monster_362.json")
        let a = try #require(MonsterAnimation.parse(try Data(contentsOf: url)))
        #expect(a.clips.map(\.id) == ["karate_chop", "always_rock", "vulcan_salute", "executive_recovery"])
        #expect(a.clips.map(\.ability) == [708, 709, 710, 711])
        #expect(a.clips.map(\.frameCount) == [25, 34, 41, 25])
        #expect(a.clips.allSatisfy { $0.fps == 12 && $0.hit < $0.frameCount })
        #expect(a.idle.durationsMs == [3250, 83, 84, 83])
    }
}
