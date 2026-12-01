import Testing
import RRFormat

/// `RR_TCP_CONNECT=host:port` (test switch): only a safe host:port reaches Ditto's transport config, whose setter is
/// fatal on a value it rejects. Same rule as Android's `tcpConnect`.
struct TcpAddressTests {
    @Test func hostAndPortPass() {
        #expect(TcpAddress.valid("127.0.0.1:4040") == "127.0.0.1:4040")
        #expect(TcpAddress.valid(" my-mac.local:4040 ") == "my-mac.local:4040")
        #expect(TcpAddress.valid("10.0.2.2:1") == "10.0.2.2:1")
    }

    @Test func anythingElseIsRefused() {
        for bad in ["", "127.0.0.1", ":4040", "127.0.0.1:", "127.0.0.1:0", "127.0.0.1:65536", "127.0.0.1:40a0",
                    "tcp://127.0.0.1:4040", "a b:4040", "host:4040:1", "x';DROP:4040"] {
            #expect(TcpAddress.valid(bad) == nil, "\(bad)")
        }
    }
}
