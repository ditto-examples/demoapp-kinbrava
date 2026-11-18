@_spi(PreviewDataStreams) import DittoSwift
import Foundation
import RRProto

/// Demo control: which Ditto transports this device keeps on.
/// Switched at runtime with read-modify-write `updateTransportConfig` (ditto-mesh-networking skill):
/// unchanged transports keep their connections, no sync restart needed.
public enum TransportMode: String, CaseIterable, Sendable, Identifiable {
    case all, wifi, p2pWifi, bluetooth

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .all: return "All"
        case .wifi: return "Wi-Fi"
        case .p2pWifi: return "P2P Wi-Fi"
        case .bluetooth: return "Bluetooth"
        }
    }

    public var detail: String {
        switch self {
        case .all: return "Every transport: Bluetooth, Wi-Fi network, peer-to-peer Wi-Fi."
        case .wifi: return "Wi-Fi network (LAN) only. Needs an access point."
        case .p2pWifi: return "Peer-to-peer Wi-Fi only: AWDL on Apple, Wi-Fi Aware on Android. They don't talk to each other, so Android phones drop off an Apple host."
        case .bluetooth: return "Bluetooth LE only. No Wi-Fi at all; works across iPhone and Android."
        }
    }

    var proto: RRTransportMode {
        switch self {
        case .all: return .all
        case .wifi: return .wifi
        case .p2pWifi: return .p2PWifi
        case .bluetooth: return .bluetooth
        }
    }

    init?(proto: RRTransportMode) {
        switch proto {
        case .all: self = .all
        case .wifi: self = .wifi
        case .p2PWifi: self = .p2pWifi
        case .bluetooth: self = .bluetooth
        default: return nil
        }
    }

    /// Test runs: RR_TRANSPORTS=ble|lan|p2p|all.
    static func fromEnvironment() -> TransportMode? {
        switch ProcessInfo.processInfo.environment["RR_TRANSPORTS"] {
        case "ble": return .bluetooth
        case "lan": return .wifi
        case "p2p": return .p2pWifi
        case "all": return .all
        default: return nil
        }
    }
}

/// Which of the three radios this device keeps on (the player's network sheet). Any combination;
/// the sheet keeps at least one on. A transport is only switched on if Ditto started with it on
/// here (`TransportDefaults`), e.g. Apple has no Wi-Fi Aware and Android no AWDL.
public struct TransportSet: Codable, Equatable, Sendable {
    public var wifi = true
    public var p2pWifi = true
    public var bluetooth = true

    public init(wifi: Bool = true, p2pWifi: Bool = true, bluetooth: Bool = true) {
        self.wifi = wifi; self.p2pWifi = p2pWifi; self.bluetooth = bluetooth
    }

    public static let all = TransportSet()

    /// The host's table-wide modes (SetTransports) as a set.
    public init(_ mode: TransportMode) {
        self.init(wifi: mode == .all || mode == .wifi, p2pWifi: mode == .all || mode == .p2pWifi,
                  bluetooth: mode == .all || mode == .bluetooth)
    }

    public var count: Int { [wifi, p2pWifi, bluetooth].filter { $0 }.count }

    /// The single mode this set equals, if any (host picker highlight).
    public var mode: TransportMode? {
        if self == .all { return .all }
        if self == TransportSet(.wifi) { return .wifi }
        if self == TransportSet(.p2pWifi) { return .p2pWifi }
        if self == TransportSet(.bluetooth) { return .bluetooth }
        return nil
    }

    public var label: String {
        if self == .all { return "All" }
        let names = [wifi ? "Wi-Fi" : nil, p2pWifi ? "P2P Wi-Fi" : nil, bluetooth ? "Bluetooth" : nil].compactMap { $0 }
        return names.isEmpty ? "Off" : names.joined(separator: " + ")
    }

    /// The player's saved choice (UserDefaults), applied at every launch.
    public static var saved: TransportSet {
        guard let data = UserDefaults.standard.data(forKey: "transports"),
              let set = try? JSONDecoder().decode(TransportSet.self, from: data) else { return .all }
        return set
    }

    public func save() {
        if let data = try? JSONEncoder().encode(self) { UserDefaults.standard.set(data, forKey: "transports") }
    }
}

/// The transports Ditto started with, so "All" restores the platform defaults rather than forcing everything on.
struct TransportDefaults: Sendable {
    let bluetooth: Bool
    let lan: Bool
    let awdl: Bool

    init(_ ditto: Ditto) {
        let p2p = ditto.transportConfig.peerToPeer
        bluetooth = p2p.bluetoothLE.isEnabled
        lan = p2p.lan.isEnabled
        awdl = p2p.awdl.isEnabled
    }

    /// Read-modify-write (ditto-mesh-networking skill: never a fresh config, which turns every radio off).
    func apply(_ set: TransportSet, to ditto: Ditto) {
        ditto.updateTransportConfig { config in
            config.peerToPeer.bluetoothLE.isEnabled = bluetooth && set.bluetooth
            config.peerToPeer.lan.isEnabled = lan && set.wifi
            config.peerToPeer.awdl.isEnabled = awdl && set.p2pWifi
        }
    }

    /// Which radios this device can turn on at all (platform + what Ditto started with).
    var available: TransportSet { TransportSet(wifi: lan, p2pWifi: awdl, bluetooth: bluetooth) }
}
