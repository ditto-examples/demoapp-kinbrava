import DittoSwift
import Foundation
import SwiftUI
import UniformTypeIdentifiers

/// Ditto 5.2 support bundles, zipped with this app's own log for troubleshooting.
///
/// SKILL-FINDING SF-015: swift-sdk only names `system_request_support_bundle()`; the Swift
/// steps (token in the result's `file` field → fetchAttachment → copy the tar) come from
/// https://docs.ditto.live/sdk/latest/deployment/support-bundles.
public enum SupportBundle {
    public enum Failure: LocalizedError {
        case dittoNotStarted, noBundle, deleted

        public var errorDescription: String? {
            switch self {
            case .dittoNotStarted: return "Ditto hasn't started yet."
            case .noBundle: return "Ditto returned no support bundle."
            case .deleted: return "The support bundle was removed before it could be saved."
            }
        }
    }

    /// Asks Ditto for a bundle (synchronous on Ditto's side: it returns once the tar is stored,
    /// or fails, e.g. over the default limit of 3 per 10 minutes), saves it next to `app-log.txt`
    /// and `app-info.txt`, and zips the folder. Returns the zip, in the temporary directory.
    public static func make(ditto: Ditto?, appLog: String, appInfo: String) async throws -> URL {
        guard let ditto else { throw Failure.dittoNotStarted }
        let result = try await ditto.store.execute(query: "EXECUTE FUNCTION system_request_support_bundle()")
        guard let item = result.items.first else { throw Failure.noBundle }
        let value = item.value
        let createdAt = (value["_id"] as? [String: Any?])?["created_at"] as? String
        let token: [String: Any]? = (value["file"] as? [String: Any?])?.compactMapValues { $0 }
            ?? (value["file"] as? [String: Any])
        item.dematerialize()
        guard let token else { throw Failure.noBundle }

        let stamp = fileStamp()
        let fm = FileManager.default
        let work = fm.temporaryDirectory.appendingPathComponent("support-\(UUID().uuidString)", isDirectory: true)
        let folder = work.appendingPathComponent("RuneRaid-Support-\(stamp)", isDirectory: true)
        try fm.createDirectory(at: folder, withIntermediateDirectories: true)

        try await fetch(token, ditto: ditto, to: folder.appendingPathComponent("ditto-support-bundle.tar"))
        try appLog.write(to: folder.appendingPathComponent("app-log.txt"), atomically: true, encoding: .utf8)
        let info = appInfo + (createdAt.map { "\nDitto bundle created at: \($0)" } ?? "")
        try info.write(to: folder.appendingPathComponent("app-info.txt"), atomically: true, encoding: .utf8)

        let zip = fm.temporaryDirectory.appendingPathComponent("RuneRaid-Support-\(stamp).zip")
        try? fm.removeItem(at: zip)
        try zipDirectory(folder, to: zip)
        try? fm.removeItem(at: work)
        AppLog.log("support bundle ready: \(zip.lastPathComponent)")
        return zip
    }

    /// The bundle's `file` field is an attachment token; locally made bundles are already on this
    /// device, so the fetch completes without the network. The fetcher is kept until it finishes
    /// (swift-sdk skill, attachments.md "Fetcher lifetime").
    private static func fetch(_ token: [String: Any], ditto: Ditto, to url: URL) async throws {
        let holder = FetcherHolder()
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            do {
                holder.fetcher = try ditto.store.fetchAttachment(token: token, deliverOn: .global(qos: .userInitiated)) { event in
                    switch event {
                    case .completed(let attachment):
                        holder.finish(continuation, Result { try attachment.copy(toPath: url.path) })
                    case .deleted:
                        holder.finish(continuation, .failure(Failure.deleted))
                    case .progress:
                        break
                    @unknown default:
                        break
                    }
                }
            } catch {
                holder.finish(continuation, .failure(error))
            }
        }
    }

    /// Zips a folder with the system's own archiver (NSFileCoordinator `.forUploading` hands
    /// back a temporary .zip of a directory); no third-party zip code needed.
    private static func zipDirectory(_ folder: URL, to zip: URL) throws {
        var coordinatorError: NSError?
        var copyError: Error?
        NSFileCoordinator().coordinate(readingItemAt: folder, options: .forUploading, error: &coordinatorError) { zipped in
            do { try FileManager.default.copyItem(at: zipped, to: zip) } catch { copyError = error }
        }
        if let error = coordinatorError ?? copyError { throw error }
    }

    private static func fileStamp() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyyMMdd-HHmmss"
        return f.string(from: Date())
    }
}

/// Keeps the attachment fetcher alive and resumes the continuation once.
private final class FetcherHolder: @unchecked Sendable {
    var fetcher: DittoAttachmentFetcher?
    private let lock = NSLock()
    private var done = false

    func finish(_ continuation: CheckedContinuation<Void, Error>, _ result: Result<Void, Error>) {
        let first: Bool = lock.withLock { defer { done = true }; return !done }
        guard first else { return }
        continuation.resume(with: result)
        fetcher = nil
    }
}

/// A finished zip for `.fileExporter` (the person picks where it goes).
public struct ZipFile: FileDocument {
    public static var readableContentTypes: [UTType] { [.zip] }
    let url: URL

    public init(url: URL) { self.url = url }
    public init(configuration: ReadConfiguration) throws { throw CocoaError(.featureUnsupported) }

    public func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        try FileWrapper(url: url, options: .immediate)
    }
}
