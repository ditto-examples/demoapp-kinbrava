import Foundation

/// The `RR_TCP_CONNECT=host:port` test switch's value, checked before it reaches Ditto's transport config (whose
/// setter is fatal on a value it rejects). Twin of Android's `tcpConnect` check in `DittoService.connectTcp`:
/// `^[A-Za-z0-9.-]{1,253}:[0-9]{1,5}$`, plus a port in 1…65535.
public enum TcpAddress {
    /// The trimmed `host:port`, or nil.
    public static func valid(_ value: String) -> String? {
        let v = value.trimmingCharacters(in: .whitespaces)
        guard v.range(of: "^[A-Za-z0-9.-]{1,253}:[0-9]{1,5}$", options: .regularExpression) != nil,
              let colon = v.lastIndex(of: ":"), let port = Int(v[v.index(after: colon)...]), (1...65535).contains(port)
        else { return nil }
        return v
    }
}
