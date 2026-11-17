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
        let url = value("DittoConnectURL")
        return DittoSettings(
            databaseID: value("DittoDatabaseID"),
            connectURL: url.isEmpty ? nil : URL(string: url),
            developmentToken: value("DittoDevelopmentToken"),
            offlineLicense: value("DittoOfflineLicense")
        )
    }
}
