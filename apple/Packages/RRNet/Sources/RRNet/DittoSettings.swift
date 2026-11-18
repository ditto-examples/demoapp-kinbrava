import Foundation

/// Ditto credentials, read from the app's Info.plist (filled from Config/Secrets.xcconfig).
public struct DittoSettings: Sendable {
    public let databaseID: String
    public let connectURL: URL?
    public let developmentToken: String
    public let offlineLicense: String

    public static func fromInfoPlist(_ bundle: Bundle = .main) -> DittoSettings {
        func value(_ key: String) -> String {
            (bundle.object(forInfoDictionaryKey: key) as? String)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        }
        // SKILL-FINDING SF-011: Data Streams fail in server mode (no NGN X.509 identity from our
        // Ditto server), so use small peers + the offline license whenever one is configured.
        // RR_USE_SERVER=1 (environment, e.g. in the Xcode scheme) opts back into the server.
        let useServer = ProcessInfo.processInfo.environment["RR_USE_SERVER"] == "1" || value("DittoOfflineLicense").isEmpty
        let url = useServer ? value("DittoConnectURL") : ""
        return DittoSettings(
            databaseID: value("DittoDatabaseID"),
            connectURL: url.isEmpty ? nil : URL(string: url),
            developmentToken: value("DittoDevelopmentToken"),
            offlineLicense: value("DittoOfflineLicense")
        )
    }
}
