import Foundation
import RRFormat
import Testing

// Booth ping (plan 2026-12-04 Task 4): the host's timed ping samples per player (`PingTrack`, `PingTracks`), which the
// booth's 60 s graphs draw (Review Focus 1: a player back on a new peer key continues its own graph).

@Suite struct PingTrackTests {
    @Test func binsHaveGapsWhereNoSampleCame() {
        var t = PingTrack()
        t.record(ms: 20, atMs: 0)
        t.record(ms: 30, atMs: 1_000)
        t.record(ms: 40, atMs: 5_000)
        let bins = t.bins(nowMs: 5_500)
        #expect(bins.count == 60)
        #expect(Array(bins.suffix(6)) == [20, 30, nil, nil, nil, 40])
        #expect(bins.prefix(54).allSatisfy { $0 == nil })
    }

    @Test func eachBinIsTheMedianOfItsSecond() {
        var t = PingTrack()
        t.record(ms: 90, atMs: 10_100)
        t.record(ms: 10, atMs: 10_400)
        t.record(ms: 50, atMs: 10_900)
        #expect(t.bins(nowMs: 10_950).last == 50)
    }

    @Test func onlyTheLastSixtySecondsAreKept() {
        var t = PingTrack()
        t.record(ms: 20, atMs: 0)
        #expect(t.bins(nowMs: 59_999).first == 20)
        #expect(t.bins(nowMs: 61_000).allSatisfy { $0 == nil })
        // A later sample drops the old one from storage too.
        t.record(ms: 25, atMs: 61_000)
        #expect(t.sampleCount == 1)
        #expect(t.bins(nowMs: 61_000).last == 25)
    }

    @Test func latestIsNilWhenStale() {
        var t = PingTrack()
        #expect(t.latest(nowMs: 0) == nil)
        t.record(ms: 33, atMs: 0)
        #expect(t.latest(nowMs: 2_999) == 33)
        #expect(t.latest(nowMs: 3_001) == nil)
    }

    /// Review Focus 1, through a fake core (`playerOf`): peer `p1` then `p2` for the same player feed one track.
    @Test func aNewPeerKeyContinuesThePlayersTrack() {
        let players = ["p1": "vex", "p2": "vex", "p3": "mara"]
        var tracks = PingTracks()
        #expect(tracks.record(peer: "p1", ms: 20, atMs: 0, playerOf: { players[$0] }) == "vex")
        #expect(tracks.record(peer: "p2", ms: 30, atMs: 1_000, playerOf: { players[$0] }) == "vex")
        tracks.record(peer: "p3", ms: 99, atMs: 1_000, playerOf: { players[$0] })
        #expect(tracks.players == ["mara", "vex"])
        #expect(Array(tracks.track(player: "vex")?.bins(nowMs: 1_500).suffix(2) ?? []) == [20, 30])
        #expect(tracks.track(player: "mara")?.latest(nowMs: 1_500) == 99)
        // A peer that speaks for nobody (a Raid phone, a stranger) is not kept.
        #expect(tracks.record(peer: "raid", ms: 5, atMs: 1_000, playerOf: { players[$0] }) == nil)
        #expect(tracks.track(player: "raid") == nil)
    }

    @Test func aTrackWithNothingInTheLastMinuteIsForgotten() {
        var tracks = PingTracks()
        tracks.record(peer: "p1", ms: 20, atMs: 0, playerOf: { _ in "vex" })
        tracks.record(peer: "p3", ms: 40, atMs: 61_000, playerOf: { _ in "mara" })
        #expect(tracks.players == ["mara"])
    }

    /// Fix round 1: a track with no sample in the last minute is gone when asked, not only when another sample arrives.
    @Test func aTrackWithNoSampleForAMinuteIsGoneWhenAsked() {
        var tracks = PingTracks()
        tracks.record(peer: "p1", ms: 20, atMs: 0, playerOf: { _ in "vex" })
        #expect(tracks.track(player: "vex", nowMs: 59_999) != nil)
        #expect(tracks.players(nowMs: 59_999) == ["vex"])
        #expect(tracks.track(player: "vex", nowMs: 60_000) == nil)
        #expect(tracks.players(nowMs: 60_000) == [])
    }

    /// Final review I2: a player who stopped sending (a "not linked" tile) keeps its last minute on the graph. At 59 s the
    /// old sample still fills its bin, the oldest one; at 60 s the track is gone.
    @Test func aNotLinkedPlayerKeepsItsLastMinuteOnTheGraph() {
        var tracks = PingTracks()
        tracks.record(peer: "p1", ms: 42, atMs: 0, playerOf: { _ in "tess" })
        let bins = tracks.track(player: "tess", nowMs: 59_000)?.bins(nowMs: 59_000)
        #expect(bins?.count == 60)
        #expect(bins?.first == 42)
        #expect(bins?.dropFirst().allSatisfy { $0 == nil } == true)
        #expect(tracks.track(player: "tess", nowMs: 60_000) == nil)
    }
}

// Task 6: the ping steps the booth's colours and the graph's dashed line use.
@Suite struct PingBandTests {
    @Test func stepsAreSixtyAndOneFifty() {
        #expect(PingBand.of(0) == .good)
        #expect(PingBand.of(59) == .good)
        #expect(PingBand.of(60) == .fair)
        #expect(PingBand.of(149) == .fair)
        #expect(PingBand.of(150) == .poor)
        #expect(PingBand.of(2_000) == .poor)
        #expect(PingBand.goodBelowMs == 60 && PingBand.fairBelowMs == 150)
    }
}
