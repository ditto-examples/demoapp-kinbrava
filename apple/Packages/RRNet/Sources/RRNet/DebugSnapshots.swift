#if os(iOS)
import UIKit

/// Debug: RR_SNAPSHOT=1 saves the app's window to Documents/snapshots/<n>.png every 10 s, so
/// test runs can check the real screen (copy off with `xcrun devicectl device copy from …`).
@MainActor
public enum DebugSnapshots {
    private static var task: Task<Void, Never>?

    public static func startIfRequested() {
        requestOrientationIfAsked()
        guard ProcessInfo.processInfo.environment["RR_SNAPSHOT"] == "1", task == nil else { return }
        let fm = FileManager.default
        guard let docs = fm.urls(for: .documentDirectory, in: .userDomainMask).first else { return }
        let dir = docs.appendingPathComponent("snapshots", isDirectory: true)
        try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
        task = Task { @MainActor in
            var n = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 10_000_000_000)
                guard let window = UIApplication.shared.connectedScenes
                    .compactMap({ $0 as? UIWindowScene }).flatMap(\.windows).first(where: \.isKeyWindow) else { continue }
                let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
                    window.drawHierarchy(in: window.bounds, afterScreenUpdates: false)
                }
                n += 1
                try? image.pngData()?.write(to: dir.appendingPathComponent(String(format: "%03d.png", n)))
            }
        }
    }

    /// Test runs: RR_ORIENTATION=landscape|portrait turns the app's window once at launch (simulators can't be turned
    /// from the command line while the Mac is locked), to check the wide and short layouts.
    private static func requestOrientationIfAsked() {
        guard let want = ProcessInfo.processInfo.environment["RR_ORIENTATION"] else { return }
        let mask: UIInterfaceOrientationMask = want == "landscape" ? .landscapeRight : .portrait
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { AppLog.log("orientation: \($0.localizedDescription)") }
            }
        }
    }
}
#else
@MainActor
public enum DebugSnapshots {
    public static func startIfRequested() {}
}
#endif
