import Testing
import RRFormat

/// StreamHub's silence rules (`StreamLiveness`):
/// - a peer silent on every topic loses all its streams (peer limit);
/// - a stream the peer pings on (remembered per peer and topic, across reopens) that goes quiet loses only that
///   stream, even while rr_ctrl stays busy (stream limit);
/// - a stream this side accepted that hears nothing at all (no Hello) loses only that stream: the half-open
///   rr_live left on the host when the phone's connect timed out after the host had opened it (SF-017);
/// - a stream this side connected, or an accepted one that got its Hello from a peer that never pings (an older
///   build), is never closed alone.
/// Kotlin twin: `StreamLivenessTest` in android/net.
struct StreamLivenessTests {
    enum Topic: Hashable { case ctrl, live }
    typealias S = StreamLiveness<Topic>.Stream
    let both = [S(peer: "p", topic: .ctrl), S(peer: "p", topic: .live)]
    let liveOnly = StreamLiveness<Topic>.Verdict(peers: [], streams: [S(peer: "p", topic: .live)])
    let none = StreamLiveness<Topic>.Verdict(peers: [], streams: [])

    /// Peer limit 3 s, stream limit 5 s.
    func opened(accepted: Bool = true) -> StreamLiveness<Topic> {
        var l = StreamLiveness<Topic>(peerLimitMs: 3_000, streamLimitMs: 5_000)
        l.opened(peer: "p", topic: .ctrl, accepted: accepted, atMs: 0)
        l.opened(peer: "p", topic: .live, accepted: accepted, atMs: 0)
        return l
    }

    func ctrlBusy(_ l: inout StreamLiveness<Topic>, until end: Int64) {
        for t in stride(from: Int64(0), through: end, by: 1_000) { l.heard(peer: "p", topic: .ctrl, ping: true, atMs: t) }
    }

    @Test func aPeerSilentOnEveryTopicLosesAllItsStreams() {
        let l = opened()
        #expect(l.check(open: both, atMs: 3_000) == none)
        #expect(l.check(open: both, atMs: 3_001) == .init(peers: ["p"], streams: []))
    }

    @Test func aLiveStreamThatStopsPingingClosesAloneWhileCtrlStaysUp() {
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: true, atMs: 1_000)
        ctrlBusy(&l, until: 10_000)
        #expect(l.check(open: both, atMs: 6_000) == none)
        #expect(l.check(open: both, atMs: 6_001) == liveOnly)
        #expect(l.check(open: both, atMs: 10_000) == liveOnly)
    }

    @Test func anAcceptedStreamThatNeverHearsAnythingClosesAlone() {
        // C1: the phone's rr_live connect timed out after the host opened it; the phone never had the stream,
        // so no Hello and no Ping ever arrive on the host's half while rr_ctrl stays busy.
        var l = opened()
        ctrlBusy(&l, until: 10_000)
        #expect(l.check(open: both, atMs: 5_000) == none)
        #expect(l.check(open: both, atMs: 5_001) == liveOnly)
    }

    @Test func aConnectedStreamThatHearsNothingIsLeftAlone() {
        // An older host sends nothing on rr_live in the lobby; the phone must not drop it.
        var l = opened(accepted: false)
        ctrlBusy(&l, until: 30_000)
        #expect(l.check(open: both, atMs: 30_000) == none)
    }

    @Test func anAcceptedStreamFromAnOlderBuildIsLeftAloneOnceItSaidHello() {
        // An older build pings on rr_ctrl only: its rr_live sends a Hello and then may stay quiet.
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: false, atMs: 500)
        ctrlBusy(&l, until: 20_000)
        #expect(l.check(open: both, atMs: 20_000) == none)
    }

    @Test func anyMessageOnLiveKeepsItAlive() {
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: true, atMs: 1_000)
        for t in stride(from: Int64(1_000), through: 10_000, by: 100) {
            l.heard(peer: "p", topic: .ctrl, ping: false, atMs: t)
            l.heard(peer: "p", topic: .live, ping: false, atMs: t) // State at 10 Hz
        }
        #expect(l.check(open: both, atMs: 10_000) == none)
    }

    @Test func aPeerThatPingedIsTimedOnAReopenedStreamFromItsOpening() {
        // Pinging is remembered per (peer, topic), so a reopened connected stream is timed from the start.
        var l = opened(accepted: false)
        l.heard(peer: "p", topic: .live, ping: true, atMs: 1_000)
        ctrlBusy(&l, until: 7_000)
        l.closed(peer: "p", topic: .live)
        l.opened(peer: "p", topic: .live, accepted: false, atMs: 8_000)
        for t in stride(from: Int64(8_000), through: 14_000, by: 1_000) { l.heard(peer: "p", topic: .ctrl, ping: true, atMs: t) }
        #expect(l.check(open: both, atMs: 13_000) == none)
        #expect(l.check(open: both, atMs: 13_001) == liveOnly)
    }

    @Test func aSilentPeerIsReportedOnceNotAlsoPerStream() {
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: true, atMs: 500)
        #expect(l.check(open: both, atMs: 9_000) == .init(peers: ["p"], streams: []))
    }

    @Test func onlyOpenStreamsAreChecked() {
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: true, atMs: 500)
        ctrlBusy(&l, until: 9_000)
        #expect(l.check(open: [S(peer: "p", topic: .ctrl)], atMs: 9_000) == none)
        #expect(l.check(open: [], atMs: 60_000) == none)
    }

    @Test func quietTimeIsTheGapSinceTheLastMessage() {
        var l = opened()
        l.heard(peer: "p", topic: .live, ping: true, atMs: 1_200)
        #expect(l.quietMs(peer: "p", topic: .live, atMs: 4_000) == 2_800)
        #expect(l.quietMs(peer: "q", topic: .live, atMs: 4_000) == nil)
    }
}
