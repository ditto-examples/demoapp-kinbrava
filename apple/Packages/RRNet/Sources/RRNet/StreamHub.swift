@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation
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
// - Ping every 1 s on rr_ctrl (both directions); a peer silent for 3 s has its streams closed.
// - Strong references to every acceptor and stream.

public enum StreamTopic: String, CaseIterable, Sendable, Hashable {
    case ctrl = "rr_ctrl"
    case live = "rr_live"

    var reliability: DittoReliability { self == .ctrl ? .reliable : .unreliable }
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

    private struct Key: Hashable { let peer: String; let topic: StreamTopic }
    private struct Inbound: Sendable { let peer: String; let topic: StreamTopic; let data: Data }

    private let ditto: Ditto
    private let rttLog: RttLog?
    private let lock = NSLock()
    // Everything below is guarded by `lock`.
    private var acceptors: [DittoAcceptor] = []
    private var streams: [Key: DittoStream] = [:]
    private var maxSize: [Key: Int] = [:]
    private var sendSeq: [Key: UInt32] = [:]
    private var lastSeq: [Key: UInt32] = [:]
    private var received: [Key: Int] = [:]
    private var receivedPerSec: [Key: Int] = [:]
    private var lastSeen: [String: Date] = [:]
    private var rtts: [String: [Int]] = [:]
    private var names: [String: String] = [:]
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

    public static let protocolVersion: UInt32 = 1
    static let silenceLimit: TimeInterval = 3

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
                    let sink = self.inbound
                    // Open inside the callback (the candidate dies when it returns).
                    let stream = try candidate.open { inbound in
                        if let data = try? inbound.payload { sink.yield(Inbound(peer: peer, topic: topic, data: data)) }
                    }
                    self.register(stream, peer: peer, topic: topic)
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
        closeStreams { $0.peer != peerKey }
    }

    public func disconnect() {
        let old: [Task<Void, Never>] = lock.withLock {
            connectTarget = nil
            defer { connectTasks = [:] }
            return Array(connectTasks.values)
        }
        old.forEach { $0.cancel() }
        closeStreams { _ in true }
    }

    private func connectLoop(_ peer: String, _ topic: StreamTopic) async {
        var backoffMs: UInt64 = 250
        while !Task.isCancelled {
            do {
                let sink = inbound
                // Run from our own task, never from a presence callback (data-streams skill).
                let stream = try await ditto.dataStreams.connect(
                    peerKey: peer, topic: topic.rawValue, reliability: topic.reliability, timeoutMs: 4_000
                ) { candidate in
                    try candidate.open { inbound in
                        if let data = try? inbound.payload { sink.yield(Inbound(peer: peer, topic: topic, data: data)) }
                    }
                }
                if Task.isCancelled { stream.close(); return }
                register(stream, peer: peer, topic: topic)
                if let hello = helloProvider?(topic) { send(hello, to: peer, on: topic) }
                note("connected \(topic.rawValue) to \(shortName(peer))")
                backoffMs = 250
                _ = try? await stream.waitUntilClosed()
                unregister(stream, peer: peer, topic: topic)
                note("\(topic.rawValue) to \(shortName(peer)) closed")
            } catch is CancellationError {
                return
            } catch {
                if Task.isCancelled { return }
                note("connect \(topic.rawValue) failed (retry in \(backoffMs) ms): \(error)")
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
        let found: (DittoStream, UInt32, Int)? = lock.withLock {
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
        let (tasks, accs, open): ([Task<Void, Never>], [DittoAcceptor], [DittoStream]) = lock.withLock {
            closed = true
            defer { connectTasks = [:]; acceptors = []; streams = [:] }
            return (Array(connectTasks.values), acceptors, Array(streams.values))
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

    private func register(_ stream: DittoStream, peer: String, topic: StreamTopic) {
        let key = Key(peer: peer, topic: topic)
        let limit = (try? stream.maxSendSize) ?? 1024
        let previous: DittoStream? = lock.withLock {
            if closed { return stream }
            let old = streams.updateValue(stream, forKey: key)
            maxSize[key] = limit
            lastSeq[key] = nil // a new stream may come from a restarted app with seq starting at 1
            lastSeen[peer] = Date()
            return old
        }
        if let previous, previous !== stream { previous.close() }
    }

    private func unregister(_ stream: DittoStream, peer: String, topic: StreamTopic) {
        let key = Key(peer: peer, topic: topic)
        lock.withLock { if streams[key] === stream { streams[key] = nil } }
    }

    private func watchClose(_ stream: DittoStream, peer: String, topic: StreamTopic) {
        Task.detached { [weak self] in
            _ = try? await stream.waitUntilClosed()
            self?.unregister(stream, peer: peer, topic: topic)
            self?.note("\(topic.rawValue) from \(self?.shortName(peer) ?? peer) closed")
        }
    }

    private func closeStreams(where match: (Key) -> Bool) {
        let doomed: [DittoStream] = lock.withLock {
            let keys = streams.keys.filter(match)
            defer { keys.forEach { streams[$0] = nil } }
            return keys.compactMap { streams[$0] }
        }
        doomed.forEach { $0.close() }
    }

    // MARK: Receiving

    private func handle(_ item: Inbound) {
        guard let envelope = try? RREnvelope(serializedBytes: item.data) else {
            note("undecodable \(item.data.count)-byte message on \(item.topic.rawValue)")
            return
        }
        let key = Key(peer: item.peer, topic: item.topic)
        let fresh: Bool = lock.withLock {
            lastSeen[item.peer] = Date()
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
            send(pong, to: item.peer, on: .ctrl)
        case .pong(let pong):
            let rtt = Int(Self.nowMs32() &- pong.clientTimeMs)
            let transports: [String] = lock.withLock {
                rtts[item.peer, default: []].append(rtt)
                if rtts[item.peer]!.count > 60 { rtts[item.peer]!.removeFirst() }
                return self.transports[item.peer] ?? []
            }
            rttLog?.append(peerKey: item.peer, peerDevice: shortName(item.peer), rttMs: rtt, transports: transports)
        default:
            messagesOut.yield(HubMessage(peerKey: item.peer, topic: item.topic, envelope: envelope))
        }
    }

    // MARK: Liveness, pings, metrics

    private func everySecond() {
        let now = Date()
        let (ctrlPeers, silent): ([String], [String]) = lock.withLock {
            receivedPerSec = received
            received = [:]
            let connected = Set(streams.keys.map(\.peer))
            let silent = connected.filter { now.timeIntervalSince(lastSeen[$0] ?? now) > Self.silenceLimit }
            return (streams.keys.filter { $0.topic == .ctrl }.map(\.peer), Array(silent))
        }
        for peer in silent {
            note("\(shortName(peer)) silent for 3 s, closing its streams")
            closeStreams { $0.peer == peer } // a player's connect loop then reconnects
        }
        var ping = RREnvelope()
        ping.ping.clientTimeMs = Self.nowMs32()
        for peer in ctrlPeers where !silent.contains(peer) { send(ping, to: peer, on: .ctrl) }

        secondsRunning += 1
        if secondsRunning % 5 == 0 { printSummary() }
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
                return "stats \(names[peer] ?? String(peer.prefix(8))): rtt last \(samples.last.map(String.init) ?? "—") ms, median \(median) ms (n=\(samples.count)), recv ctrl \(ctrl)/s live \(live)/s, via \(route.isEmpty ? "routed" : route)"
            }
        }
        lines.forEach { print("[RuneRaid] hub(\(role.rawValue)): \($0)") }
    }

    private func updatePresence(_ graph: DittoPresenceGraph) {
        let local = graph.localPeer
        // The player's hero name from presence metadata (DittoBootstrap.setPlayer), else the device name.
        var names: [String: String] = [local.peerKey: PlayerMetadata.name(local.peerMetadata) ?? local.deviceName]
        for peer in graph.remotePeers { names[peer.peerKey] = PlayerMetadata.name(peer.peerMetadata) ?? peer.deviceName }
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
                    deviceName: names[key] ?? String(key.prefix(8)),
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

    func shortName(_ peer: String) -> String {
        lock.withLock { names[peer] } ?? String(peer.prefix(8))
    }

    private func note(_ text: String) {
        print("[RuneRaid] hub(\(role.rawValue)): \(text)")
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

    /// Monotonic milliseconds, truncated to 32 bits (Ping/Pong client_time_ms).
    static func nowMs32() -> UInt32 {
        UInt32(truncatingIfNeeded: DispatchTime.now().uptimeNanoseconds / 1_000_000)
    }
}
