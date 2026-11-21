/// StreamHub's silence rules, kept free of Ditto so they can be unit tested (Kotlin twin: `StreamLiveness.kt`).
///
/// Ditto refuses a new stream on a (peer, topic) that still has one open (SF-016), so a stream whose other end is
/// gone must be closed by the app, or every reconnect on that topic fails with `Rejected(ConnectionRejected)`.
/// - **Peer rule** (`peerLimitMs`): a peer that has sent nothing on any topic for longer than the limit is silent;
///   the hub closes all its streams.
/// - **Pinging rule** (`streamLimitMs`): both hubs ping every open stream once a second. Once a peer has pinged on
///   a topic, that is remembered for the (peer, topic), across reopens. A stream on such a topic that gets nothing
///   for longer than the limit (counted from its last message, or from its opening) is closed alone, even while
///   the peer still talks on the other topic.
/// - **Accepted rule** (`streamLimitMs`): every build sends a Hello first on each stream it connects. A stream this
///   side *accepted* that hears nothing at all within the limit is closed alone: it is the half-open end left when
///   the connector's handshake timed out after this side had opened it (SF-017).
/// - A stream this side connected, or an accepted one that got its Hello from a peer that never pings (an older
///   build), is never closed alone.
public struct StreamLiveness<Topic: Hashable> {
    public struct Stream: Hashable, Sendable where Topic: Sendable {
        public let peer: String
        public let topic: Topic
        public init(peer: String, topic: Topic) { self.peer = peer; self.topic = topic }
    }

    public struct Verdict: Equatable {
        /// Peers silent on every topic: close all their streams.
        public var peers: [String]
        /// Streams silent on their own while the peer is still talking: close just these.
        public var streams: [Stream]
        public init(peers: [String], streams: [Stream]) { self.peers = peers; self.streams = streams }
    }

    public let peerLimitMs: Int64
    public let streamLimitMs: Int64
    private var lastHeard: [Stream: Int64] = [:]   // last message, or the opening
    private var lastPeer: [String: Int64] = [:]
    private var pinging: Set<Stream> = []          // sticky across reopens
    private var unheardAccepted: Set<Stream> = []  // accepted, nothing heard since opening

    public init(peerLimitMs: Int64, streamLimitMs: Int64) {
        self.peerLimitMs = peerLimitMs
        self.streamLimitMs = streamLimitMs
    }

    /// A new stream (`accepted`: this side bound the topic and opened the peer's candidate).
    public mutating func opened(peer: String, topic: Topic, accepted: Bool, atMs now: Int64) {
        let key = Stream(peer: peer, topic: topic)
        lastHeard[key] = now
        lastPeer[peer] = now
        if accepted { unheardAccepted.insert(key) } else { unheardAccepted.remove(key) }
    }

    /// Any message arrived (`ping`: it was a Ping).
    public mutating func heard(peer: String, topic: Topic, ping: Bool, atMs now: Int64) {
        let key = Stream(peer: peer, topic: topic)
        lastHeard[key] = now
        lastPeer[peer] = now
        unheardAccepted.remove(key)
        if ping { pinging.insert(key) }
    }

    public mutating func closed(peer: String, topic: Topic) {
        let key = Stream(peer: peer, topic: topic)
        lastHeard[key] = nil
        unheardAccepted.remove(key)
    }

    /// Milliseconds since the stream's last message (or its opening); nil if it isn't open.
    public func quietMs(peer: String, topic: Topic, atMs now: Int64) -> Int64? {
        lastHeard[Stream(peer: peer, topic: topic)].map { now - $0 }
    }

    public func check(open: [Stream], atMs now: Int64) -> Verdict {
        var peers: [String] = []
        for stream in open where !peers.contains(stream.peer) {
            if now - (lastPeer[stream.peer] ?? now) > peerLimitMs { peers.append(stream.peer) }
        }
        var streams: [Stream] = []
        for stream in open where !peers.contains(stream.peer) && !streams.contains(stream) {
            guard pinging.contains(stream) || unheardAccepted.contains(stream) else { continue }
            if now - (lastHeard[stream] ?? now) > streamLimitMs { streams.append(stream) }
        }
        return Verdict(peers: peers.sorted(), streams: streams)
    }
}
