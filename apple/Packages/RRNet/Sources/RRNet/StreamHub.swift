@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
import RRFormat
import RRProto

// StreamHub: the one place that touches the Data Streams preview API on Apple platforms
// (docs/07-prototype-plan.md, "The StreamHub interface"). Written from the Ditto data-streams
// skill and swift-sdk references/data-streams.md (5.2.0, @_spi(PreviewDataStreams)).
//
// Rules it implements (docs/02-technical-architecture.md, "Shared connection rules"):
// - Host binds rr_ctrl (reliable) + rr_live (unreliable) and keeps both acceptors.
// - Player connects to the host on both topics, one loop per topic, backoff 250 ms → 4 s.
// - The connecting side sends Hello first on each stream.
// - Receive callbacks only copy bytes into a queue; decoding happens on a separate task.
// - Drop stale/duplicate seq per (peer, topic), wraparound-aware.
// - Ping every 1 s on every open stream (both directions, Pong on the same topic; RTT from rr_ctrl); an Arena hub's
//   rr_ctrl is pinged every 250 ms for its first 5 s (PingCadence), for the clock-offset samples of the countdown.
//   A peer silent on every topic for 3 s has all its streams closed. One stream is closed alone after
//   5 s if the peer pings on that topic and it went quiet, or if we accepted it and never heard its
//   Hello (StreamLiveness). Ditto refuses a second stream on a (peer, topic) that still has one open
//   (SF-016), and a connect that timed out can leave our accepted end open (SF-017), so a half-open
//   rr_live must be closed here or the phone's reconnects fail with Rejected(ConnectionRejected) forever.
// - Strong references to every acceptor and stream.
// - Host only (booth ping): `onRtt` hands out each rr_ctrl round trip and `skipPing` holds a peer's Pings while it
//   says so. Parity exception: the Kotlin hub has neither (Android is never a tournament host; plan Decision 4).

public enum StreamTopic: String, CaseIterable, Sendable, Hashable {
    case ctrl = "rr_ctrl"
    case live = "rr_live"

    var reliability: DittoDataStreamReliability { self == .ctrl ? .reliable : .unreliable }
}

public enum HubRole: String, Sendable { case host, player, arena }

/// One remote peer as the hub sees it.
public struct HubPeer: Identifiable, Sendable, Equatable {
    public var id: String { peerKey }
    public let peerKey: String
    public var deviceName: String
    public var openTopics: Set<StreamTopic>
    /// Last round trip and the median of the last 20.
    public var rttMs: Int?
    public var rttMedianMs: Int?
    /// The last 60 round trips (one per second), oldest first, for the live graph.
    public var rttHistory: [Int]
    /// Direct Ditto connections between us and this peer (presence). Empty = routed via another peer.
    public var transports: [String]
    /// Messages received per second, per topic.
    public var receivedPerSec: [StreamTopic: Int]
    public var secondsSinceSeen: Double?
}

/// One edge in the presence graph, for the "Show the mesh" overlay.
public struct MeshLink: Identifiable, Sendable, Equatable {
    public var id: String { "\(a)|\(b)|\(type)" }
    public let a: String
    public let b: String
    public let type: String
}

/// A decoded message for the app (Ping/Pong are handled inside the hub).
public struct HubMessage: Sendable {
    public let peerKey: String
    public let topic: StreamTopic
    public let envelope: RREnvelope
}

/// What the screens show. Updated by the hub 4 times a second.
@MainActor
@Observable
public final class HubState {
    public var peers: [HubPeer] = []
    public var mesh: [MeshLink] = []
    public var localName = ""
    public var events: [String] = []
    public var rttLogPath = ""
    public init() {}
}

public final class StreamHub: @unchecked Sendable {
    public let role: HubRole
    public let state: HubState
    public let messages: AsyncStream<HubMessage>

    /// Player: the Hello sent first on each new stream.
    public var helloProvider: (@Sendable (StreamTopic) -> RREnvelope)?

    /// Host only (booth ping, plan 2026-12-04 Decision 4; no Kotlin twin: Android is never a tournament host): every
    /// round trip measured on `rr_ctrl` (peer key, ms, `Self.nowMs()` when the Pong came). Called on the hub's worker,
    /// off the main actor: copy the values out and hop.
    public var onRtt: (@Sendable (String, Int, Int64) -> Void)? {
        get { hookLock.withLock { _onRtt } }
        set { hookLock.withLock { _onRtt = newValue } }
    }
    /// Host only (Decision 4): true for a peer the hub must not Ping now (an idle tournament link while a match counts
    /// down or is live, `TourneyMatchCore.pingPaused`). Its own Pings are still answered, so both ends stay alive. Called
    /// from the 250 ms ping tick, off the main actor: it must be cheap and thread-safe.
    public var skipPing: (@Sendable (String) -> Bool)? {
        get { hookLock.withLock { _skipPing } }
        set { hookLock.withLock { _skipPing = newValue } }
    }
    /// The hooks are set on the main actor while the hub runs and read on its workers: guarded by their own lock (never
    /// held while a hook runs, so a hook may use the hub).
    private let hookLock = NSLock()
    private var _onRtt: (@Sendable (String, Int, Int64) -> Void)?
    private var _skipPing: (@Sendable (String) -> Bool)?

    private struct Key: Hashable { let peer: String; let topic: StreamTopic }
    private struct Inbound: Sendable { let peer: String; let topic: StreamTopic; let data: Data }

    private let ditto: Ditto
    private let rttLog: RttLog?
    private let lock = NSLock()
    // Everything below is guarded by `lock`.
    private var acceptors: [DittoDataStreamAcceptor] = []
    private var streams: [Key: DittoDataStream] = [:]
    private var maxSize: [Key: Int] = [:]
    private var sendSeq: [Key: UInt32] = [:]
    private var lastSeq: [Key: UInt32] = [:]
    private var received: [Key: Int] = [:]
    private var receivedPerSec: [Key: Int] = [:]
    private var lastSeen: [String: Date] = [:]
    private var liveness = StreamLiveness<StreamTopic>(peerLimitMs: Int64(StreamHub.silenceLimit * 1000),
                                                       streamLimitMs: Int64(StreamHub.streamSilenceLimit * 1000))
    /// When each open stream was registered and when it was last Pinged (`Self.nowMs()`), for `pingDue`.
    private var pingClock: [Key: (openedAtMs: Int64, lastPingMs: Int64)] = [:]
    private var maxGapMs: [Key: Int64] = [:] // longest gap between messages per stream since the last stats line
    private var rtts: [String: [Int]] = [:]
    /// Each peer's monotonic clock minus mine, from rr_ctrl Pongs (`clockOffsetMs`).
    private var clockOffsets: [String: ClockOffset] = [:]
    private var names: [String: String] = [:]
    /// Every name a peer has had in presence this session: a peer that just left presence keeps its hero name on the
    /// host's PLAYERS cards until its streams close (never a peer-key prefix while it was ever named).
    private var knownNames: [String: String] = [:]
    /// Each peer's device code (presence metadata `code`), for the stats records.
    private var codes: [String: String] = [:]
    private var transports: [String: [String]] = [:]
    private var mesh: [MeshLink] = []
    private var events: [String] = []
    private var connectTasks: [StreamTopic: Task<Void, Never>] = [:]
    private var connectTarget: String?
    private var closed = false

    private let inbound: AsyncStream<Inbound>.Continuation
    private let messagesOut: AsyncStream<HubMessage>.Continuation
    private var workers: [Task<Void, Never>] = []
    private var presenceObserver: DittoObserver?

    /// 4: themed runs (castle Wing values, castle monster and Blood Tithe wire ids old builds don't know).
    /// 5: room results (RoomResults / ContinueRoom): an older phone never continues, so every room would wait out the timeout for it.
    /// 6: the Greenmaw jungle (Normal): jungle Wing values, jungle monster and Thunder Rush wire ids old builds don't know.
    /// 7: Ditto Office (hidden run): the Office Cubes Wing, Adam Fish (362) and his moves 708–711 (a new heal kind), which an
    /// older phone can't name, warn about or draw; PhaseChange.special_run.
    /// 8: the Arena's kill order: ArenaCast.hlc and ArenaKo.hlc (a phone without them can't settle a double knockout the
    /// same way as its opponent) and Pong.responder_time_ms (the clock offset behind the stamps).
    /// 9: the Arena's agreed start: ArenaStart (one start and one time-out for both heroes); an older phone would never
    /// send or understand it. Arena phones also write `protocol` in their `arenaMatches` players entry.
    /// 10: PvP Tournament matches (Tourney* messages 50–58).
    /// 11: PvP Tournament watching (TOURNEY_ROLE_SPECTATOR, TourneyHello.watch, TourneyWelcome.full).
    /// 12: PvP Tournament 2v2 (TourneySeat.team, TourneyWelcome.team, TourneyOutcome.winner_team, TourneyHeroState.guarded, TourneyAssist, TourneyHit.aimed_slot).
    /// 13: tournament booth ping (TourneyRole.LINKED).
    public static let protocolVersion: UInt32 = 14
    static let silenceLimit: TimeInterval = 3
    /// One stream quiet while its peer still talks on the other topic (StreamLiveness). 5 s = 4 lost Pings in a
    /// row; the longest gap measured on any stream in a Bluetooth-only Normal raid was 1.1 s (2026-11-20).
    static let streamSilenceLimit: TimeInterval = 5

    @MainActor
    public init(ditto: Ditto, role: HubRole) {
        self.ditto = ditto
        self.role = role
        self.state = HubState()
        let localName = ditto.presence.graph.localPeer.deviceName
        self.rttLog = RttLog(role: role.rawValue, localDevice: localName)
        state.localName = localName
        state.rttLogPath = rttLog?.path ?? "(not writable)"

        var inboundCont: AsyncStream<Inbound>.Continuation!
        let inboundStream = AsyncStream<Inbound>(bufferingPolicy: .bufferingNewest(1024)) { inboundCont = $0 }
        inbound = inboundCont
        var messagesCont: AsyncStream<HubMessage>.Continuation!
        messages = AsyncStream(bufferingPolicy: .bufferingNewest(1024)) { messagesCont = $0 }
        messagesOut = messagesCont

        workers.append(Task.detached { [weak self] in
            for await item in inboundStream { self?.handle(item) }
        })
        workers.append(Task.detached { [weak self] in
            var tick = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 250_000_000)
                guard let self else { return }
                tick += 1
                if tick % 4 == 0 { self.everySecond() }
                self.sendPings()
                await self.publish()
            }
        })
        presenceObserver = ditto.presence.observe { @Sendable [weak self] graph in
            self?.updatePresence(graph)
        }
    }

    // MARK: Host

    /// Host: bind both topics. Throws if a topic is already bound in this process.
    public func bind() throws {
        for topic in StreamTopic.allCases {
            let acceptor = try ditto.dataStreams.bindTopic(topic.rawValue, reliability: topic.reliability) { [weak self] candidate in
                guard let self else { return }
                do {
                    let peer = try candidate.peerKey
                    // Logged before open, so "callback never ran" can be told from "opened, then closed".
                    self.note("accept \(topic.rawValue) from \(self.shortName(peer)): candidate")
                    let sink = self.inbound
                    // Open inside the callback (the candidate dies when it returns).
                    let stream = try candidate.open { inbound in
                        if let data = try? inbound.payload { sink.yield(Inbound(peer: peer, topic: topic, data: data)) }
                    }
                    let replaced = self.register(stream, peer: peer, topic: topic, accepted: true)
                    self.note("accept \(topic.rawValue) from \(self.shortName(peer)): opened\(replaced ? ", closed the older one" : "")")
                    self.watchClose(stream, peer: peer, topic: topic)
                } catch {
                    self.note("accept on \(topic.rawValue) failed: \(error)")
                }
            }
            lock.withLock { acceptors.append(acceptor) }
        }
        note("bound \(StreamTopic.allCases.map(\.rawValue).joined(separator: " + "))")
    }

    // MARK: Player

    /// Player: connect to `peerKey` on both topics and keep reconnecting until `disconnect()`.
    public func connect(to peerKey: String) {
        let previous: [Task<Void, Never>] = lock.withLock {
            guard connectTarget != peerKey else { return [] }
            connectTarget = peerKey
            let old = Array(connectTasks.values)
            connectTasks = [:]
            for topic in StreamTopic.allCases {
                connectTasks[topic] = Task.detached { [weak self] in await self?.connectLoop(peerKey, topic) }
            }
            return old
        }
        previous.forEach { $0.cancel() }
        closeStreams(why: "connecting to another host") { $0.peer != peerKey }
    }

    public func disconnect() {
        let old: [Task<Void, Never>] = lock.withLock {
            connectTarget = nil
            defer { connectTasks = [:] }
            return Array(connectTasks.values)
        }
        old.forEach { $0.cancel() }
        closeStreams(why: "disconnect") { _ in true }
    }

    private func connectLoop(_ peer: String, _ topic: StreamTopic) async {
        var backoffMs: UInt64 = 250
        var attempt = 0
        while !Task.isCancelled {
            attempt += 1
            do {
                note("connect \(topic.rawValue) to \(shortName(peer)): attempt \(attempt)")
                let sink = inbound
                let gate = TestGate() // RR_DROP_LIVE=…:abandon mutes a stream without closing it
                // Run from our own task, never from a presence callback (data-streams skill).
                let timeoutMs = takeTestTimeout(topic) ?? 4_000
                if timeoutMs != 4_000 { note("TEST RR_DROP_LIVE: connect \(topic.rawValue) with a \(timeoutMs) ms handshake timeout") }
                let stream = try await ditto.dataStreams.connect(
                    peerKey: peer, topic: topic.rawValue, reliability: topic.reliability, timeoutMs: timeoutMs
                ) { candidate in
                    try candidate.open { inbound in
                        guard !gate.abandoned else { return }
                        if let data = try? inbound.payload { sink.yield(Inbound(peer: peer, topic: topic, data: data)) }
                    }
                }
                if Task.isCancelled { stream.close(); return }
                register(stream, peer: peer, topic: topic, accepted: false)
                if let hello = helloProvider?(topic) { send(hello, to: peer, on: topic) }
                note("connected \(topic.rawValue) to \(shortName(peer)) (attempt \(attempt))")
                backoffMs = 250
                attempt = 0
                let drop = scheduleTestDrop(stream, peer: peer, topic: topic, gate: gate)
                let status = await closeStatus(stream)
                if let drop, !gate.fired { drop.cancel(); Self.testDropLock.withLock { Self.testDropDone = false } } // re-arm on the next stream
                if gate.abandoned { note("abandoned \(topic.rawValue) to \(shortName(peer)) closed: \(status)"); return }
                unregister(stream, peer: peer, topic: topic)
                note("\(topic.rawValue) to \(shortName(peer)) closed: \(status)")
            } catch is CancellationError {
                return
            } catch {
                if Task.isCancelled { return }
                // `Rejected(InvalidTarget)`: Ditto has no route to that peer key (SF-019). Say whether presence has it, so
                // "the host is gone / a stale table" can be told from "the host is here but the stream won't open".
                let presenceNote = lock.withLock { names[peer] } == nil ? " [not in presence]" : ""
                note("connect \(topic.rawValue) failed (retry in \(backoffMs) ms): \(error)\(presenceNote)")
            }
            if Task.isCancelled { return }
            let jitter = UInt64.random(in: 0...(backoffMs / 4))
            try? await Task.sleep(nanoseconds: (backoffMs + jitter) * 1_000_000)
            backoffMs = min(backoffMs * 2, 4_000)
        }
    }

    // MARK: Sending

    /// Stamps the per-(peer, topic) seq and sends. Returns false if there's no open stream.
    @discardableResult
    public func send(_ envelope: RREnvelope, to peer: String, on topic: StreamTopic) -> Bool {
        let key = Key(peer: peer, topic: topic)
        let found: (DittoDataStream, UInt32, Int)? = lock.withLock {
            guard let stream = streams[key] else { return nil }
            let seq = (sendSeq[key] ?? 0) &+ 1
            sendSeq[key] = seq
            return (stream, seq, maxSize[key] ?? 1024)
        }
        guard let (stream, seq, limit) = found else { return false }
        var message = envelope
        message.seq = seq
        do {
            let data: Data = try message.serializedBytes()
            guard data.count <= limit else { note("message of \(data.count) bytes exceeds maxSendSize \(limit)"); return false }
            try stream.sendAndForget(data)
            return true
        } catch {
            note("send on \(topic.rawValue) failed: \(error)")
            return false
        }
    }

    /// Sends to every peer with an open stream on `topic`.
    public func broadcast(_ envelope: RREnvelope, on topic: StreamTopic) {
        let peers = lock.withLock { streams.keys.filter { $0.topic == topic }.map(\.peer) }
        for peer in peers { send(envelope, to: peer, on: topic) }
    }

    public func close() {
        let (tasks, accs, open): ([Task<Void, Never>], [DittoDataStreamAcceptor], [DittoDataStream]) = lock.withLock {
            closed = true
            defer { connectTasks = [:]; acceptors = []; streams = [:]; pingClock = [:]; testAbandoned = [] }
            return (Array(connectTasks.values), acceptors, Array(streams.values) + testAbandoned)
        }
        // Order (swift-sdk data-streams.md, "Closing"): cancel tasks → streams → acceptors.
        tasks.forEach { $0.cancel() }
        open.forEach { $0.close() }
        accs.forEach { $0.close() }
        workers.forEach { $0.cancel() }
        presenceObserver?.stop()
        inbound.finish()
        messagesOut.finish()
    }

    deinit { close() }

    // MARK: Stream bookkeeping

    /// Returns true when it replaced (and closed) an older stream for the same peer and topic.
    @discardableResult
    private func register(_ stream: DittoDataStream, peer: String, topic: StreamTopic, accepted: Bool) -> Bool {
        let key = Key(peer: peer, topic: topic)
        let limit = (try? stream.maxSendSize) ?? 1024
        let previous: DittoDataStream? = lock.withLock {
            if closed { return stream }
            let old = streams.updateValue(stream, forKey: key)
            let now = Self.nowMs()
            liveness.opened(peer: peer, topic: topic, accepted: accepted, atMs: now)
            pingClock[key] = (now, now) // the first Ping is one interval after the stream opens
            maxSize[key] = limit
            lastSeq[key] = nil // a new stream may come from a restarted app with seq starting at 1
            lastSeen[peer] = Date()
            return old
        }
        if let previous, previous !== stream { previous.close(); return true }
        return false
    }

    private func unregister(_ stream: DittoDataStream, peer: String, topic: StreamTopic) {
        let key = Key(peer: peer, topic: topic)
        lock.withLock {
            if streams[key] === stream { streams[key] = nil; pingClock[key] = nil; liveness.closed(peer: peer, topic: topic) }
        }
    }

    private func watchClose(_ stream: DittoDataStream, peer: String, topic: StreamTopic) {
        Task.detached { [weak self] in
            let status = await Self.closeStatus(stream)
            self?.unregister(stream, peer: peer, topic: topic)
            self?.note("\(topic.rawValue) from \(self?.shortName(peer) ?? peer) closed: \(status)")
        }
    }

    /// How a stream ended, for the log: `closedByRemote`, `closedByLocal`, or the error.
    private func closeStatus(_ stream: DittoDataStream) async -> String { await Self.closeStatus(stream) }
    private static func closeStatus(_ stream: DittoDataStream) async -> String {
        do { return "\(try await stream.waitUntilClosed())" } catch { return "error \(error)" }
    }

    private func closeStreams(why: String, where match: (Key) -> Bool) {
        let doomed: [(Key, DittoDataStream)] = lock.withLock {
            let keys = streams.keys.filter(match)
            defer { keys.forEach { streams[$0] = nil; pingClock[$0] = nil; liveness.closed(peer: $0.peer, topic: $0.topic) } }
            return keys.compactMap { key in streams[key].map { (key, $0) } }
        }
        for (key, stream) in doomed {
            note("closing \(key.topic.rawValue) with \(shortName(key.peer)): \(why)")
            stream.close()
        }
    }

    // MARK: Test switch: drop one stream (RR_DROP_LIVE)

    /// `RR_DROP_LIVE=<s>:close|abandon|dup` (player only, test runs), once per launch, `<s>` seconds after
    /// rr_live connects; rr_ctrl is never touched:
    /// - `close` closes this phone's rr_live (a clean close the host sees);
    /// - `abandon` makes this phone forget its rr_live without closing it (it ignores what arrives on it and
    ///   reconnects), which leaves the host holding a stream the phone no longer uses: a half-open stream,
    ///   like a close the host never hears about;
    /// - `dup` opens a second rr_live to the same host while the first is open, logs the result, closes it;
    /// - `orphan` closes this phone's rr_live and gives the next 3 rr_live connects a 25 ms handshake timeout, so the
    ///   phone gives up after the host may already have opened the stream (the half-open end of SF-017).
    static let testDrop: (seconds: Double, mode: String)? = {
        guard let spec = ProcessInfo.processInfo.environment["RR_DROP_LIVE"] else { return nil }
        let parts = spec.split(separator: ":")
        guard parts.count == 2, let s = Double(parts[0]), ["close", "abandon", "dup", "orphan"].contains(String(parts[1])) else { return nil }
        return (s, String(parts[1]))
    }()
    nonisolated(unsafe) private static var testDropDone = false // guarded by testDropLock
    private static let testDropLock = NSLock()
    private var testAbandoned: [DittoDataStream] = [] // guarded by `lock`; closed by close()
    private var testShortConnects = 0 // guarded by `lock`; RR_DROP_LIVE=…:orphan

    /// `orphan`: the next few rr_live connects use a handshake timeout far below the round trip.
    private func takeTestTimeout(_ topic: StreamTopic) -> UInt32? {
        lock.withLock {
            guard topic == .live, testShortConnects > 0 else { return nil }
            testShortConnects -= 1
            return 25
        }
    }

    /// Test switch state for one connected stream (RR_DROP_LIVE=…:abandon).
    final class TestGate: @unchecked Sendable {
        private let lock = NSLock()
        private var _abandoned = false
        private var _fired = false
        var abandoned: Bool {
            get { lock.withLock { _abandoned } }
            set { lock.withLock { _abandoned = newValue } }
        }
        var fired: Bool {
            get { lock.withLock { _fired } }
            set { lock.withLock { _fired = newValue } }
        }
    }

    private func scheduleTestDrop(_ stream: DittoDataStream, peer: String, topic: StreamTopic, gate: TestGate) -> Task<Void, Never>? {
        guard role == .player, topic == .live, let drop = Self.testDrop else { return nil }
        let go: Bool = Self.testDropLock.withLock { defer { Self.testDropDone = true }; return !Self.testDropDone }
        guard go else { return nil }
        return Task.detached { [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(drop.seconds * 1_000_000_000))
            guard let self, !Task.isCancelled else { return }
            gate.fired = true
            if drop.mode == "close" {
                self.note("TEST RR_DROP_LIVE: closing this phone's rr_live (rr_ctrl stays up)")
                stream.close()
            } else if drop.mode == "orphan" {
                self.note("TEST RR_DROP_LIVE: closing this phone's rr_live; the next rr_live connects time out after 25 ms")
                self.lock.withLock { self.testShortConnects = 3 }
                stream.close()
            } else if drop.mode == "abandon" {
                self.note("TEST RR_DROP_LIVE: abandoning this phone's rr_live without closing it (rr_ctrl stays up)")
                gate.abandoned = true
                self.unregister(stream, peer: peer, topic: topic)
                self.lock.withLock {
                    self.testAbandoned.append(stream)
                    guard self.connectTarget == peer else { return }
                    self.connectTasks[topic] = Task.detached { [weak self] in await self?.connectLoop(peer, topic) }
                }
            } else {
                self.note("TEST RR_DROP_LIVE: second rr_live connect while the first is open")
                do {
                    let extra = try await self.ditto.dataStreams.connect(
                        peerKey: peer, topic: topic.rawValue, reliability: topic.reliability, timeoutMs: 4_000
                    ) { candidate in try candidate.open() }
                    self.note("TEST RR_DROP_LIVE: second rr_live opened")
                    try? await Task.sleep(nanoseconds: 2_000_000_000)
                    extra.close()
                } catch {
                    self.note("TEST RR_DROP_LIVE: second rr_live failed: \(error)")
                }
            }
        }
    }

    // MARK: Receiving

    private func handle(_ item: Inbound) {
        guard let envelope = try? RREnvelope(serializedBytes: item.data) else {
            note("undecodable \(item.data.count)-byte message on \(item.topic.rawValue)")
            return
        }
        let key = Key(peer: item.peer, topic: item.topic)
        let isPing: Bool = { if case .ping = envelope.body { return true }; return false }()
        let fresh: Bool = lock.withLock {
            lastSeen[item.peer] = Date()
            let now = Self.nowMs()
            if let gap = liveness.quietMs(peer: item.peer, topic: item.topic, atMs: now) { maxGapMs[key] = max(maxGapMs[key] ?? 0, gap) }
            liveness.heard(peer: item.peer, topic: item.topic, ping: isPing, atMs: now)
            if let last = lastSeq[key] {
                let ahead = envelope.seq &- last // wraparound-aware: 1 ..< 2^31 counts as newer
                if ahead == 0 || ahead >= 0x8000_0000 { return false }
            }
            lastSeq[key] = envelope.seq
            received[key, default: 0] += 1
            return true
        }
        guard fresh else { return }

        switch envelope.body {
        case .ping(let ping):
            var pong = RREnvelope()
            pong.pong.clientTimeMs = ping.clientTimeMs
            pong.pong.responderTimeMs = UInt64(clamping: Self.nowMs())
            send(pong, to: item.peer, on: item.topic) // same topic: keeps that stream's liveness fresh both ways
        case .pong(let pong):
            guard item.topic == .ctrl else { return } // RTT (graph, CSV) is measured on rr_ctrl only
            let rtt = Int(Self.nowMs32() &- pong.clientTimeMs)
            let transports: [String] = lock.withLock {
                rtts[item.peer, default: []].append(rtt)
                if rtts[item.peer]!.count > 60 { rtts[item.peer]!.removeFirst() }
                if pong.responderTimeMs != 0 {
                    clockOffsets[item.peer, default: ClockOffset()].add(nowMs: Self.nowMs(), rttMs: rtt, responderMs: Int64(clamping: pong.responderTimeMs))
                }
                return self.transports[item.peer] ?? []
            }
            rttLog?.append(peerKey: item.peer, peerDevice: shortName(item.peer), rttMs: rtt, transports: transports)
            let onRtt = self.onRtt // read once (lock-guarded)
            onRtt?(item.peer, rtt, Self.nowMs())
        default:
            messagesOut.yield(HubMessage(peerKey: item.peer, topic: item.topic, envelope: envelope))
        }
    }

    /// `peer`'s monotonic clock (`nowMs`) minus mine, measured from rr_ctrl Pongs (the shortest recent round trip); nil
    /// before the first Pong. The Arena's match clock: the phone with the larger peer key adds it to its own clock.
    public func clockOffsetMs(_ peer: String) -> Int64? { lock.withLock { clockOffsets[peer]?.offsetMs } }

    // MARK: Liveness, pings, metrics

    private func everySecond() {
        let verdict: StreamLiveness<StreamTopic>.Verdict = lock.withLock {
            receivedPerSec = received
            received = [:]
            return liveness.check(open: streams.keys.map { .init(peer: $0.peer, topic: $0.topic) }, atMs: Self.nowMs())
        }
        for peer in verdict.peers {
            note("\(shortName(peer)) silent for 3 s, closing its streams")
            closeStreams(why: "peer silent for 3 s") { $0.peer == peer } // a player's connect loop then reconnects
        }
        // SKILL-FINDING SF-016: Ditto refuses a new stream while a half-open one stays open; close quiet streams ourselves.
        // SKILL-FINDING SF-017: a connect that timed out (HandshakeTimedOut) can leave our accepted end open; StreamLiveness closes an accepted stream that never hears its Hello.
        for quiet in verdict.streams {
            // Half-open: the other side's end of this stream is gone, but the peer still talks on the other topic.
            note("\(quiet.topic.rawValue) from \(shortName(quiet.peer)) silent for \(Int(Self.streamSilenceLimit)) s while the peer is still up, closing it")
            closeStreams(why: "stream silent for \(Int(Self.streamSilenceLimit)) s") { $0.peer == quiet.peer && $0.topic == quiet.topic }
        }
        secondsRunning += 1
        if secondsRunning % 5 == 0 { printSummary() }
    }

    /// Every 250 ms tick: Ping each open stream that is due (`pingDue`). 1 s per stream, except an Arena hub's `rr_ctrl`,
    /// which gets 250 ms for its first 5 s so the 3 s countdown has about 12 clock-offset samples, not 3. Streams
    /// that everySecond just closed are already out of `streams`, so they get no Ping. Liveness is unchanged: it
    /// still runs once a second, and a Ping only ever makes a peer more recently heard.
    private func sendPings() {
        let now = Self.nowMs()
        let role = pingRole
        // Peers the host skips now (booth ping): asked once per tick, outside the lock.
        let skip = skipPing // read once per tick (lock-guarded)
        let skipped: Set<String> = skip.map { skip in Set(lock.withLock { Set(streams.keys.map(\.peer)) }.filter(skip)) } ?? []
        let due: [Key] = lock.withLock {
            var keys: [Key] = []
            for key in streams.keys {
                guard let clock = pingClock[key], !skipped.contains(key.peer) else { continue }
                if pingDue(role: role, topic: key.topic == .ctrl ? .ctrl : .live, nowMs: now, streamOpenedAtMs: clock.openedAtMs, lastPingMs: clock.lastPingMs) {
                    pingClock[key] = (clock.openedAtMs, now)
                    keys.append(key)
                }
            }
            return keys
        }
        guard !due.isEmpty else { return }
        var ping = RREnvelope()
        ping.ping.clientTimeMs = Self.nowMs32()
        for key in due { send(ping, to: key.peer, on: key.topic) }
    }

    private var pingRole: PingRole {
        switch role { case .host: .host; case .player: .player; case .arena: .arena }
    }

    private var secondsRunning = 0

    /// One line per peer every 5 s, for the device console (Xcode / Console.app / logcat).
    private func printSummary() {
        let lines: [String] = lock.withLock {
            Set(streams.keys.map(\.peer)).sorted().map { peer in
                let samples = Array((rtts[peer] ?? []).suffix(20))
                let median = samples.isEmpty ? "—" : String(samples.sorted()[samples.count / 2])
                let ctrl = receivedPerSec[Key(peer: peer, topic: .ctrl)] ?? 0
                let live = receivedPerSec[Key(peer: peer, topic: .live)] ?? 0
                let route = (transports[peer] ?? []).joined(separator: "+")
                let open = StreamTopic.allCases.filter { streams[Key(peer: peer, topic: $0)] != nil }.map(\.rawValue).joined(separator: "+")
                let now = Self.nowMs()
                // Longest gap between two messages (or since the last one) per stream in these 5 s: picks the silence limits.
                let gaps = StreamTopic.allCases.compactMap { topic -> String? in
                    let key = Key(peer: peer, topic: topic)
                    guard streams[key] != nil else { return nil }
                    let gap = max(maxGapMs[key] ?? 0, liveness.quietMs(peer: peer, topic: topic, atMs: now) ?? 0)
                    return "\(topic == .ctrl ? "ctrl" : "live") \(gap)"
                }.joined(separator: " ")
                return "stats \(names[peer] ?? Self.shortKey(peer)) [\(Self.shortKey(peer))] streams \(open): rtt last \(samples.last.map(String.init) ?? "—") ms, median \(median) ms (n=\(samples.count)), recv ctrl \(ctrl)/s live \(live)/s, max gap ms \(gaps), via \(route.isEmpty ? "routed" : route)"
            }
        }
        lock.withLock { maxGapMs = [:] }
        lines.forEach { AppLog.log("hub(\(role.rawValue)): \($0)") }
    }

    private func updatePresence(_ graph: DittoPresenceGraph) {
        let local = graph.localPeer
        // The player's hero name from presence metadata (DittoBootstrap.setPlayer), else the device name.
        var names: [String: String] = [local.peerKey: PlayerMetadata.name(local.peerMetadata) ?? local.deviceName]
        for peer in graph.remotePeers { names[peer.peerKey] = PlayerMetadata.name(peer.peerMetadata) ?? peer.deviceName }
        var codes: [String: String] = [:]
        for peer in graph.remotePeers { if let code = (peer.peerMetadata["code"] ?? nil) as? String { codes[peer.peerKey] = code } }
        var direct: [String: [String]] = [:]
        for connection in local.connections {
            let other = connection.peer1 == local.peerKey ? connection.peer2 : connection.peer1
            direct[other, default: []].append(connection.type.rawValue)
        }
        var links: [MeshLink] = []
        for connection in graph.allConnectionsByID().values {
            links.append(MeshLink(a: names[connection.peer1] ?? String(connection.peer1.prefix(8)),
                                  b: names[connection.peer2] ?? String(connection.peer2.prefix(8)),
                                  type: connection.type.rawValue))
        }
        links.sort { ($0.a, $0.b, $0.type) < ($1.a, $1.b, $1.type) }
        lock.withLock {
            self.names = names
            self.knownNames.merge(names) { _, new in new }
            self.codes = codes
            self.transports = direct.mapValues { Array(Set($0)).sorted() }
            self.mesh = links
        }
    }

    private func publish() async {
        let now = Date()
        let snapshot: ([HubPeer], [MeshLink], [String]) = lock.withLock {
            let peerKeys = Set(streams.keys.map(\.peer)).union(lastSeen.keys.filter { now.timeIntervalSince(lastSeen[$0]!) < 30 })
            let peers = peerKeys.sorted().map { key -> HubPeer in
                let history = rtts[key] ?? []
                let samples = Array(history.suffix(20))
                return HubPeer(
                    peerKey: key,
                    deviceName: names[key] ?? knownNames[key] ?? String(key.prefix(8)),
                    openTopics: Set(StreamTopic.allCases.filter { streams[Key(peer: key, topic: $0)] != nil }),
                    rttMs: samples.last,
                    rttMedianMs: samples.isEmpty ? nil : samples.sorted()[samples.count / 2],
                    rttHistory: history,
                    transports: transports[key] ?? [],
                    receivedPerSec: Dictionary(uniqueKeysWithValues: StreamTopic.allCases.map { ($0, receivedPerSec[Key(peer: key, topic: $0)] ?? 0) }),
                    secondsSinceSeen: lastSeen[key].map { now.timeIntervalSince($0) }
                )
            }
            return (peers, mesh, events)
        }
        await MainActor.run {
            if state.peers != snapshot.0 { state.peers = snapshot.0 }
            if state.mesh != snapshot.1 { state.mesh = snapshot.1 }
            if state.events != snapshot.2 { state.events = snapshot.2 }
        }
    }

    // MARK: Helpers

    /// The peer's device code from its presence metadata (`code`), if it sent one.
    func deviceCode(_ peer: String) -> String? {
        lock.withLock { codes[peer] }
    }

    func shortName(_ peer: String) -> String {
        knownName(peer) ?? Self.shortKey(peer)
    }

    /// The peer's name from presence (hero name, else device name), nil while it is not in presence (not seen yet, or
    /// gone). A seat's name uses this through `SeatName`, so a dropped phone keeps its hero name.
    func knownName(_ peer: String) -> String? {
        lock.withLock { names[peer] ?? knownNames[peer] } // a peer that just left presence keeps its name
    }

    /// A peer key for the log: its first 17 characters, as Ditto logs it (`ditto.peer.key.prefix`). The first 8
    /// (`pkAocCgk`) are the same for every peer, so they can't tell the iPad from a gone host.
    static func shortKey(_ key: String) -> String { String(key.prefix(17)) }

    private func note(_ text: String) {
        AppLog.log("hub(\(role.rawValue)): \(text)")
        let stamp = Self.clockFormatter.string(from: Date())
        lock.withLock {
            events.append("\(stamp) \(text)")
            if events.count > 12 { events.removeFirst(events.count - 12) }
        }
    }

    private static let clockFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm:ss"
        return f
    }()

    /// Monotonic milliseconds (liveness).
    public static func nowMs() -> Int64 { Int64(DispatchTime.now().uptimeNanoseconds / 1_000_000) }

    /// Monotonic milliseconds, truncated to 32 bits (Ping/Pong client_time_ms).
    static func nowMs32() -> UInt32 {
        UInt32(truncatingIfNeeded: DispatchTime.now().uptimeNanoseconds / 1_000_000)
    }
}
