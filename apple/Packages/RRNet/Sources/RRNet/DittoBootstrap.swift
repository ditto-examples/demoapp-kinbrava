@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import Observation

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
    public var error: String?

    public init() {}
}

public enum DittoBootstrapError: LocalizedError {
    case missingDatabaseID
    case missingOfflineLicense

    public var errorDescription: String? {
        switch self {
        case .missingDatabaseID:
            return "Missing Ditto database ID. Copy apple/Config/Secrets.xcconfig.example to Secrets.xcconfig."
        case .missingOfflineLicense:
            return "No connect URL and no offline license. Set one of them in apple/Config/Secrets.xcconfig."
        }
    }
}

/// Owns the single Ditto instance for the app (Ditto swift-sdk skill: one instance, app-owned).
public final class DittoBootstrap: @unchecked Sendable {
    public let status: DittoStatus
    public private(set) var ditto: Ditto?
    private var presenceObserver: DittoObserver?

    /// Pass a status object to share one; by default a new one is created.
    /// The default is built inside the initializer (which runs on the main actor),
    /// not as a default argument, because DittoStatus is main-actor isolated.
    @MainActor
    public init(status: DittoStatus? = nil) {
        self.status = status ?? DittoStatus()
    }

    /// Opens Ditto with Data Streams enabled, authenticates or activates, and starts sync.
    public func start(settings: DittoSettings = .fromInfoPlist()) async {
        do {
            try await open(settings: settings)
        } catch {
            print("[RuneRaid] Ditto failed to start: \(error)")
            let message = error.localizedDescription
            await MainActor.run { status.error = message }
        }
    }

    private func open(settings: DittoSettings) async throws {
        guard !settings.databaseID.isEmpty else { throw DittoBootstrapError.missingDatabaseID }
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
                        if let error { print("[RuneRaid] Ditto login failed: \(error)") }
                        continuation.resume()
                    }
                }
            }
        } else {
            try ditto.setOfflineOnlyLicenseToken(settings.offlineLicense)
        }

        // With NGN enabled, sync.start() needs a large stack in debug builds; start it on a
        // dedicated thread (swift-sdk skill, references/data-streams.md, "Stack caveat").
        try await startSyncOnLargeStack(ditto)

        // Touch the preview SPI so a missing import fails the build now, not in Phase 3.
        let streamsEndpoint = ditto.dataStreams
        let localPeerKey = ditto.presence.graph.localPeer.peerKey
        print("[RuneRaid] Ditto \(Ditto.version) started; peerKey=\(localPeerKey); dataStreams=\(type(of: streamsEndpoint))")

        let syncActive = ditto.sync.isActive
        await MainActor.run {
            status.mode = useServer ? "Ditto Server + development token" : "Small peers only (offline license)"
            status.started = true
            status.syncActive = syncActive
            status.dataStreamsEnabled = true
            status.localPeerKey = localPeerKey
            status.error = nil
        }

        let status = self.status
        presenceObserver = ditto.presence.observe { @Sendable graph in
            let peers = graph.remotePeers.map { "\($0.deviceName) · \($0.peerKey.prefix(12))…" }
            Task { @MainActor in status.remotePeers = peers }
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
