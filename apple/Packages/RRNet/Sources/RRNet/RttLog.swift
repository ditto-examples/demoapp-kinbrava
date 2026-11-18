import Foundation

/// Appends one CSV row per Ping/Pong round trip (docs/07-prototype-plan.md, Phase 3).
/// File: <Documents>/latency/rtt-<role>-<device>-<start time>.csv. Summarize with tools/latency/summarize.py.
final class RttLog: @unchecked Sendable {
    let path: String
    private let role: String
    private let localDevice: String
    private let queue = DispatchQueue(label: "runeraid.rttlog")
    private let handle: FileHandle

    init?(role: String, localDevice: String) {
        self.role = role
        self.localDevice = Self.clean(localDevice)
        let fm = FileManager.default
        guard let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first else { return nil }
        let dir = docs.appendingPathComponent("latency", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        let stamp = ISO8601DateFormatter().string(from: Date()).replacingOccurrences(of: ":", with: "")
        let file = dir.appendingPathComponent("rtt-\(role)-\(self.localDevice.replacingOccurrences(of: " ", with: "_"))-\(stamp).csv")
        guard fm.createFile(atPath: file.path, contents: Data(RttLog.header.utf8)),
              let handle = try? FileHandle(forWritingTo: file) else { return nil }
        handle.seekToEndOfFile()
        self.handle = handle
        self.path = file.path
    }

    static let header = "wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports\n"

    func append(peerKey: String, peerDevice: String, rttMs: Int, transports: [String]) {
        let wall = Int(Date().timeIntervalSince1970 * 1000)
        let route = transports.isEmpty ? "routed" : transports.joined(separator: "+")
        let line = "\(wall),\(role),\(localDevice),\(peerKey),\(Self.clean(peerDevice)),\(rttMs),\(route)\n"
        queue.async { [handle] in handle.write(Data(line.utf8)) }
    }

    private static func clean(_ s: String) -> String { s.replacingOccurrences(of: ",", with: " ") }

    deinit { try? handle.close() }
}
