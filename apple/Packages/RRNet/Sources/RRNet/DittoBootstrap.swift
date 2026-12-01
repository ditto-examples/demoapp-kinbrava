@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation

/// Thread-safe holder for the stats rules (see `DittoStatus.rulesBox`).
public final class StatsRulesBox: @unchecked Sendable {
    private let lock = NSLock()
    private var value: StatsRules?
    public var rules: StatsRules? {
        get { lock.withLock { value } }
        set { lock.withLock { value = newValue } }
    }
}

/// What the Phase 0 diagnostics screen shows.
@MainActor
@Observable
public final class DittoStatus {
    public var sdkVersion: String = Ditto.version
    public var mode: String = ""
    public var started = false
    public var syncActive = false
    public var dataStreamsEnabled = false
    public var localPeerKey = ""
    public var remotePeers: [String] = []
    public var transportMode: TransportMode = .all
    /// What's on right now (the player's sheet, or the host's table-wide switch).
    public var transportSet: TransportSet = .all
    /// Radios Ditto started with on this device (the sheet greys out the rest).
    public var transportsAvailable: TransportSet = .all
    public var error: String?
    /// Where Ditto keeps its store and its log files (`absolutePersistenceDirectory`).
    public var persistencePath = ""
    /// Event stats documents held on this device, per collection (`runs`, `arenaResults`, `claims`; `StatsSync`).
    public var statsCounts: [String: Int] = [:]
    /// Every event stats document on this device, as JSON, live (`StatsSync`): the leaderboard, claims and MY CODES.
    public var statsData = StatsData()
    /// The shared Kotlin stats rules, set by the app at launch (`StatsRules`); nil until then.
    public var statsRules: StatsRules? // observed: a screen opened before the app set it redraws once it is set
    /// A locked mirror of `statsRules` that `StatsSync` reads off the main thread to parse each change before it is
    /// published. Set both with `installStatsRules`.
    @ObservationIgnored public nonisolated let rulesBox = StatsRulesBox()
    /// PvP Tournament documents held on this device, per collection (`tournaments`, `tournamentEntries`; `TournamentSync`).
    public var tourneyCounts: [String: Int] = [:]
    /// Every PvP Tournament document on this device (newer than this launch − 24 h), as JSON, live (`TournamentSync`).
    public var tourneyData = TourneyData()

    public func installStatsRules(_ rules: StatsRules) {
        statsRules = rules
        rulesBox.rules = rules
    }

    public init() {}
}

public enum DittoBootstrapError: LocalizedError {
    case missingDatabaseID
    case missingOfflineLicense
    case invalidConnectURL(String)

    public var errorDescription: String? {
        switch self {
        case .missingDatabaseID:
            return "Missing Ditto database ID. Copy apple/Config/Secrets.xcconfig.example to Secrets.xcconfig."
        case .missingOfflineLicense:
            return "No connect URL and no offline license. Set one of them in apple/Config/Secrets.xcconfig."
        case .invalidConnectURL(let value):
            return "Ditto connect URL \"\(value)\" has no host. In Secrets.xcconfig, // starts a comment: write https:/$()/your-host, not https://your-host."
        }
    }
}

/// Owns the single Ditto instance for the app (Ditto swift-sdk skill: one instance, app-owned).
public final class DittoBootstrap: @unchecked Sendable {
    public let status: DittoStatus
    public private(set) var ditto: Ditto?
    private var presenceObserver: DittoObserver?
    private var transportDefaults: TransportDefaults?
    /// The event stats subscriptions (`runs`, `arenaResults`, `claims`), on every device from start.
    public private(set) var stats: StatsSync?
    /// The PvP Tournament subscriptions (`tournaments`, `tournamentEntries`), on every device from start.
    public private(set) var tournaments: TournamentSync?

    /// Pass a status object to share one; by default a new one is created.
    /// The default is built inside the initializer (which runs on the main actor),
    /// not as a default argument, because DittoStatus is main-actor isolated.
    @MainActor
    public init(status: DittoStatus? = nil) {
        self.status = status ?? DittoStatus()
    }

    private let startLock = NSLock()
    private var startRequested = false

    /// Opens Ditto with Data Streams enabled, authenticates or activates, and starts sync.
    /// Only the first call opens Ditto: a second open on the same store fails with "File already locked" (a second
    /// Mac window did that before the apps became single-window; `LaunchOnce`).
    public func start(settings: DittoSettings = .fromInfoPlist()) async {
        let first = startLock.withLock { () -> Bool in
            defer { startRequested = true }
            return !startRequested
        }
        guard first else {
            AppLog.log("Ditto start asked for again in this process; ignored (one Ditto per process)")
            return
        }
        do {
            try await open(settings: settings)
        } catch {
            AppLog.log("Ditto failed to start: \(error)", level: .error)
            let message = error.localizedDescription
            await MainActor.run { status.error = message }
        }
    }

    private func open(settings: DittoSettings) async throws {
        // Ditto logs at the saved level, copied into the host inspector's Ditto Logs tab.
        await MainActor.run { DittoLog.startCapture() }
        guard !settings.databaseID.isEmpty else { throw DittoBootstrapError.missingDatabaseID }
        if let url = settings.connectURL, (url.host ?? "").isEmpty {
            throw DittoBootstrapError.invalidConnectURL(url.absoluteString)
        }
        let useServer = settings.connectURL != nil
        if !useServer && settings.offlineLicense.isEmpty { throw DittoBootstrapError.missingOfflineLicense }

        let connect: DittoConfigConnect
        if let url = settings.connectURL {
            connect = .server(url: url)
        } else {
            connect = .smallPeersOnly()
        }
        let config = DittoConfig(
            databaseID: settings.databaseID,
            connect: connect,
            persistenceDirectory: nil, // <Application Support>/ditto-{databaseID}
            // Data Streams are off by default; read once, at open
            // (https://docs.ditto.live/sdk/latest/sync/data-streams).
            // ngn_sync_enabled stays at its default (false), as the docs say.
            systemParameters: ["ngn_data_streams_enabled": .bool(true)]
        )
        let ditto = try await Ditto.open(config: config)
        self.ditto = ditto

        if useServer {
            // Install before sync.start(); it is @Sendable and async (swift-sdk skill, connect.md).
            let token = settings.developmentToken
            ditto.auth?.expirationHandler = { ditto, _ in
                await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                    ditto.auth?.login(token: token, provider: .development) { _, error in
                        if let error { AppLog.log("Ditto login failed: \(error)", level: .error) }
                        continuation.resume()
                    }
                }
            }
        } else {
            try ditto.setOfflineOnlyLicenseToken(settings.offlineLicense)
        }

        transportDefaults = TransportDefaults(ditto)
        // Test runs: RR_TRANSPORTS=ble|lan|p2p starts with only those transports.
        // Test runs: RR_TCP_LISTEN=4040 accepts direct TCP connections (ditto-mesh-networking skill,
        // transports.md §6), e.g. from an Android emulator, which can't discover peers over mDNS but
        // can reach this Mac at 10.0.2.2.
        // RR_TCP_LISTEN_LOCAL=1 binds it to 127.0.0.1 instead of every interface (ditto-mesh-networking transports.md §6:
        // bind an interface IP, never "localhost"), so only processes on this Mac (simulators) can connect.
        // Test runs: RR_TCP_CONNECT=127.0.0.1:4040 connects to such a listener (`connect.tcpServers`, swift-sdk
        // transports.md and data-streams.md). With RR_TRANSPORTS=ble on two simulators (no Bluetooth there) and a
        // loopback listener, the two are each other's only peer: an isolated two-device mesh on one Mac.
        let env = ProcessInfo.processInfo.environment
        if let port = env["RR_TCP_LISTEN"].flatMap(UInt16.init), port > 0 {
            let ip = env["RR_TCP_LISTEN_LOCAL"] == "1" ? "127.0.0.1" : "0.0.0.0"
            ditto.updateTransportConfig { config in
                config.listen.tcp.isEnabled = true
                config.listen.tcp.interfaceIP = ip
                config.listen.tcp.port = port
            }
            AppLog.log("TCP listener on \(ip):\(port) (test switch)")
        }
        if let value = env["RR_TCP_CONNECT"] {
            // The transport config setter is fatal on a value Ditto rejects (swift-sdk transports.md): accept only
            // host:port with safe characters and a port in 1…65535 (as Android's tcpConnect).
            if let address = TcpAddress.valid(value) {
                ditto.updateTransportConfig { config in config.connect.tcpServers.insert(address) }
                AppLog.log("TCP peer \(address) (test switch)")
            } else {
                AppLog.log("ignoring RR_TCP_CONNECT=\(value): not host:port", level: .error)
            }
        }
        let available = transportDefaults?.available ?? .all
        await MainActor.run { status.transportsAvailable = available }
        if let mode = TransportMode.fromEnvironment() {
            await setTransports(mode)
        } else if TransportSet.saved != .all {
            await setTransports(TransportSet.saved) // the player's saved network choice
        }

        // Hero name etc. in presence metadata before sync starts, so the first handshake carries it.
        applyPlayerMetadata()

        // With NGN enabled, sync.start() needs a large stack in debug builds; start it on a
        // dedicated thread (swift-sdk skill, references/data-streams.md, "Stack caveat").
        try await startSyncOnLargeStack(ditto)
        // Event stats records sync to every device, host and phone alike (StatsSync).
        stats = StatsSync(ditto: ditto, status: status)
        // PvP Tournament documents too, so any device relays them (TournamentSync).
        tournaments = TournamentSync(ditto: ditto, status: status)

        // Touch the preview SPI so a missing import fails the build now, not in Phase 3.
        let streamsEndpoint = ditto.dataStreams
        let localPeerKey = ditto.presence.graph.localPeer.peerKey
        AppLog.log("Ditto \(Ditto.version) started; peerKey=\(localPeerKey); dataStreams=\(type(of: streamsEndpoint))")

        let syncActive = ditto.sync.isActive
        let persistencePath = ditto.absolutePersistenceDirectory.path
        await MainActor.run {
            status.persistencePath = persistencePath
            status.mode = useServer ? "Ditto Server + development token" : "Small peers only (offline license)"
            status.started = true
            status.syncActive = syncActive
            status.dataStreamsEnabled = true
            status.localPeerKey = localPeerKey
            status.error = nil
        }

        let presenceStatus = self.status
        presenceObserver = ditto.presence.observe { @Sendable graph in
            let peers = graph.remotePeers.map { "\($0.deviceName) · \($0.peerKey.prefix(12))…" }
            Task { @MainActor in presenceStatus.remotePeers = peers }
        }
    }

    /// Tell the mesh who this player is: the selected hero's name, class and portrait go into Ditto
    /// presence peer metadata (swift-sdk skill, presence.md "Peer metadata"; docs "End-user defined
    /// peer metadata"), so hosts and opponents show "Freya" instead of the device name.
    public func setPlayer(name: String, classID: String, portraitID: Int) {
        metadataLock.withLock {
            pendingPlayer = PlayerMetadata(name: name, classID: classID, portraitID: portraitID, place: place)
        }
        applyPlayerMetadata()
    }

    /// No hero any more (CLEAR PLAYERS FROM DEVICE): presence metadata goes back to `{code, at}`.
    public func clearPlayer() {
        metadataLock.withLock { pendingPlayer = nil }
        applyPlayerMetadata()
    }

    /// Where the player is (menu, lobby, raid, arena); re-sent only when it changes.
    public func setPlace(_ place: PresencePlace) {
        let changed: Bool = metadataLock.withLock {
            guard self.place != place else { return false }
            self.place = place
            pendingPlayer?.place = place
            return hostTable == nil
        }
        if changed { applyPlayerMetadata() }
    }

    /// Hosts: tell the mesh this peer is the table host (the mesh graph draws it as "HOST · ABCD").
    public func setHost(table: String) {
        metadataLock.withLock { hostTable = table }
        applyPlayerMetadata()
    }

    private let metadataLock = NSLock()
    private var pendingPlayer: PlayerMetadata?
    private var hostTable: String?
    private var place: PresencePlace = .menu

    private func applyPlayerMetadata() {
        guard let ditto else { return }
        let (player, table) = metadataLock.withLock { (pendingPlayer, hostTable) }
        let metadata: [String: Any?]
        if let table {
            metadata = ["role": "host", "code": DeviceCode.current, "table": table]
        } else if let player {
            metadata = player.dictionary
        } else {
            // No hero yet: still send the device code so the mesh graph can tell this device apart.
            metadata = ["code": DeviceCode.current, "at": metadataLock.withLock { place.rawValue }]
        }
        do {
            try ditto.presence.setPeerMetadata(metadata)
            AppLog.log("presence metadata: \(metadata.compactMapValues { $0 })")
        } catch {
            AppLog.log("presence metadata rejected: \(error)", level: .warning)
        }
    }

    /// Demo control: keep only the transports for `mode` (takes effect at once, no sync restart).
    public func setTransports(_ mode: TransportMode) async {
        await setTransports(TransportSet(mode))
    }

    /// Keep exactly these radios on (takes effect at once, no sync restart).
    public func setTransports(_ set: TransportSet) async {
        guard let ditto, let defaults = transportDefaults else { return }
        defaults.apply(set, to: ditto)
        AppLog.log("transports: \(set.label)")
        await MainActor.run {
            status.transportSet = set
            status.transportMode = set.mode ?? .all
        }
    }

    private func startSyncOnLargeStack(_ ditto: Ditto) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            let thread = Thread { continuation.resume(with: Result { try ditto.sync.start() }) }
            thread.stackSize = 64 << 20
            thread.start()
        }
    }
}
