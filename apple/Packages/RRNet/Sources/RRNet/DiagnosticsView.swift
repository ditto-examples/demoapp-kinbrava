import SwiftUI

/// Phase 0 diagnostics: is Ditto up, what is our peer key, who can we see?
public struct DiagnosticsView: View {
    private let title: String
    private let rulesBanner: String
    private let status: DittoStatus

    public init(title: String, rulesBanner: String, status: DittoStatus) {
        self.title = title
        self.rulesBanner = rulesBanner
        self.status = status
    }

    public var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(title)
                    .font(.title2.bold())
                    .foregroundStyle(Color(red: 1.0, green: 0.84, blue: 0.37))
                line("Ditto SDK", status.sdkVersion)
                line("Mode", status.mode.isEmpty ? "starting…" : status.mode)
                line("Sync active", String(status.syncActive))
                line("Data Streams", status.dataStreamsEnabled ? "enabled (ngn_data_streams_enabled)" : "off")
                line("Local peer key", status.localPeerKey.isEmpty ? "—" : status.localPeerKey)
                line("Remote peers (\(status.remotePeers.count))",
                     status.remotePeers.isEmpty ? "none yet" : status.remotePeers.joined(separator: "\n"))
                line("Shared rules", rulesBanner)
                if let error = status.error {
                    line("Error", error, color: Color(red: 1.0, green: 0.48, blue: 0.27))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(24)
        }
        .background(Color(red: 0.08, green: 0.06, blue: 0.11))
    }

    private func line(_ label: String, _ value: String, color: Color = Color(red: 0.95, green: 0.92, blue: 0.85)) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label.uppercased())
                .font(.caption)
                .foregroundStyle(Color(red: 0.73, green: 0.68, blue: 0.82))
            Text(value)
                .font(.system(.body, design: .monospaced))
                .foregroundStyle(color)
                .textSelection(.enabled)
        }
    }
}
