import DittoSwift
import SwiftUI
#if canImport(UIKit)
import UIKit
#else
import AppKit
#endif

/// The host's inspector drawer: Application Information, Peers, Ditto Logs and Application Logs.
struct HostInspectorView: View {
    let table: TableHost
    let bootstrap: DittoBootstrap

    enum Tab: String, CaseIterable, Identifiable {
        case info = "App Info", peers = "Peers", ditto = "Ditto Logs", app = "App Logs"
        var id: String { rawValue }
    }

    @State private var tab: Tab = .info

    var body: some View {
        VStack(spacing: 0) {
            Picker("Inspector", selection: $tab) {
                ForEach(Tab.allCases) { Text($0.rawValue).tag($0) }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .padding(12)
            switch tab {
            case .info: AppInfoPane(table: table, bootstrap: bootstrap)
            case .peers: PeersPane(bootstrap: bootstrap)
            case .ditto: LogTerminal(buffer: DittoLog.buffer, emptyText: "No Ditto log lines yet at this level.")
            case .app: LogTerminal(buffer: AppLog.buffer, emptyText: "No application log lines yet.")
            }
        }
        .background(Palette.background.ignoresSafeArea())
    }
}

// MARK: Application information

struct AppInfoPane: View {
    let table: TableHost
    let bootstrap: DittoBootstrap
    private var status: DittoStatus { bootstrap.status }

    @State private var level: DittoLogLevel = DittoLog.savedLevel
    @State private var making = false
    @State private var bundle: ZipFile?
    @State private var exporting = false
    @State private var bundleMessage: String?
    @State private var bundleFailed = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                section("APPLICATION") {
                    row("App", "\(AppInfo.name) \(AppInfo.version) (\(AppInfo.build))")
                    row("Bundle ID", AppInfo.bundleID)
                    row("Platform", AppInfo.platform)
                    row("Device", AppInfo.deviceName)
                    row("Table", "\(table.joinCode) · \(TableHost.eventID):\(table.tableNo)")
                }
                section("DITTO") {
                    row("SDK version", status.sdkVersion)
                    row("Mode", status.mode.isEmpty ? "starting…" : status.mode)
                    row("Sync active", status.syncActive ? "yes" : "no")
                    row("Data Streams", status.dataStreamsEnabled ? "on (ngn_data_streams_enabled)" : "off")
                    row("Transports", status.transportSet.label)
                    row("Peer key", status.localPeerKey.isEmpty ? "—" : status.localPeerKey)
                    row("Remote peers", "\(status.remotePeers.count)")
                    logLevelButton
                }
                section("FILES") {
                    row("Ditto store and logs", status.persistencePath.isEmpty ? "—" : status.persistencePath)
                    row("RTT log (CSV)", table.hub?.state.rttLogPath ?? "—")
                    row("App log", "In memory (last \(AppLog.buffer.capacity) lines); saved into each support bundle")
                }
                section("SUPPORT") {
                    Text("A support bundle zips Ditto's own diagnostics (logs, config snapshot; Ditto 5.2+) with this app's log, for troubleshooting. It can contain peer keys and file paths.")
                        .font(.px(.caption2)).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
                    PixelButton(making ? "MAKING BUNDLE…" : "GENERATE SUPPORT BUNDLE", icon: "doc.zipper", compact: true) { makeBundle() }
                        .disabled(making || bootstrap.ditto == nil)
                    if let bundleMessage {
                        Text(bundleMessage).font(.px(.caption, .bold))
                            .foregroundStyle(bundleFailed ? Palette.warn : Palette.ok)
                            .textSelection(.enabled)
                    }
                }
            }
            .padding(.horizontal, 14).padding(.bottom, 20)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .fileExporter(isPresented: $exporting, document: bundle, contentType: .zip,
                      defaultFilename: bundle?.url.deletingPathExtension().lastPathComponent ?? "RuneRaid-Support") { result in
            switch result {
            case .success(let url):
                bundleFailed = false
                bundleMessage = "Saved \(url.lastPathComponent)"
                AppLog.log("support bundle saved to \(url.path)")
            case .failure(let error):
                bundleFailed = true
                bundleMessage = "Not saved: \(error.localizedDescription)"
            }
            if let url = bundle?.url { try? FileManager.default.removeItem(at: url) }
            bundle = nil
        }
    }

    private var logLevelButton: some View {
        Menu {
            Picker("Ditto log level", selection: $level) {
                ForEach(DittoLogLevel.pickerOrder, id: \.rawValue) { Text($0.label).tag($0) }
            }
            .pickerStyle(.inline)
        } label: {
            HStack {
                Image(systemName: "slider.horizontal.3")
                Text("Ditto log level: \(level.label)").font(.px(.callout, .bold))
                Spacer()
                Image(systemName: "chevron.up.chevron.down").font(.caption)
            }
            .foregroundStyle(Palette.gold)
            .padding(10)
            .background(Color.black.opacity(0.3), in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).stroke(Palette.gold.opacity(0.5)))
        }
        .menuStyle(.button)
        .buttonStyle(.plain)
        .onChange(of: level) { _, new in DittoLog.setLevel(new) }
        .accessibilityLabel("Ditto log level, \(level.label)")
    }

    private func makeBundle() {
        making = true
        bundleMessage = nil
        let ditto = bootstrap.ditto
        let appLog = AppLog.buffer.text()
        let info = infoText()
        Task {
            do {
                let url = try await SupportBundle.make(ditto: ditto, appLog: appLog, appInfo: info)
                bundle = ZipFile(url: url)
                exporting = true // the person picks where the zip goes
            } catch {
                bundleFailed = true
                bundleMessage = "Support bundle failed: \(error.localizedDescription)"
                AppLog.log("support bundle failed: \(error)", level: .error)
            }
            making = false
        }
    }

    /// The same facts as this pane, as text for `app-info.txt` in the bundle.
    private func infoText() -> String {
        """
        \(AppInfo.name) \(AppInfo.version) (\(AppInfo.build)) · \(AppInfo.bundleID)
        Platform: \(AppInfo.platform) · Device: \(AppInfo.deviceName)
        Role: host · Table \(table.joinCode) (\(TableHost.eventID):\(table.tableNo)) · players \(table.players.count)
        Ditto \(status.sdkVersion) · \(status.mode) · sync active \(status.syncActive) · data streams \(status.dataStreamsEnabled)
        Ditto log level: \(DittoLogger.minimumLogLevel.label)
        Transports: \(status.transportSet.label) (available: \(status.transportsAvailable.label)) · whole table: \(table.tableTransports?.label ?? "never switched")
        Peer key: \(status.localPeerKey)
        Remote peers (\(status.remotePeers.count)):
        \(status.remotePeers.map { "  \($0)" }.joined(separator: "\n"))
        Ditto store: \(status.persistencePath)
        RTT log: \(table.hub?.state.rttLogPath ?? "—")
        Generated: \(Date().formatted(.iso8601))
        """
    }

    private func section<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.px(.caption)).foregroundStyle(Palette.muted)
            content()
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.panel, in: RoundedRectangle(cornerRadius: 8))
    }

    private func row(_ label: String, _ value: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label.uppercased()).font(.px(.caption2)).foregroundStyle(Palette.muted)
            Text(value).font(.px(.callout)).foregroundStyle(Palette.text).textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// Bundle and device facts for the App Info pane.
enum AppInfo {
    static var name: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String
            ?? Bundle.main.object(forInfoDictionaryKey: "CFBundleName") as? String ?? "Rune Raid Host"
    }
    static var version: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "—" }
    static var build: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "—" }
    static var bundleID: String { Bundle.main.bundleIdentifier ?? "—" }

    static var platform: String {
        let os = ProcessInfo.processInfo.operatingSystemVersion
        let v = "\(os.majorVersion).\(os.minorVersion).\(os.patchVersion)"
        #if os(macOS)
        return "macOS \(v)"
        #else
        return "\(UIDevice.current.systemName) \(v) · \(UIDevice.current.model)"
        #endif
    }

    @MainActor static var deviceName: String {
        #if os(macOS)
        return Host.current().localizedName ?? ProcessInfo.processInfo.hostName
        #else
        return UIDevice.current.name
        #endif
    }
}

// MARK: Log terminal

/// A terminal-style view of a LogBuffer: newest at the bottom, follows new lines unless paused,
/// with a filter, copy and clear.
struct LogTerminal: View {
    let buffer: LogBuffer
    let emptyText: String

    @State private var filter = ""
    @State private var follow = true

    private var shown: [LogLine] {
        let f = filter.trimmingCharacters(in: .whitespaces)
        return f.isEmpty ? buffer.lines : buffer.lines.filter { $0.message.localizedCaseInsensitiveContains(f) }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                TextField("Filter", text: $filter)
                    .textFieldStyle(.roundedBorder)
                    .font(.system(.caption, design: .monospaced))
                Button { follow.toggle() } label: {
                    Image(systemName: follow ? "arrow.down.to.line.circle.fill" : "pause.circle")
                }
                .help(follow ? "Following new lines" : "Paused")
                .accessibilityLabel(follow ? "Following new lines; tap to pause" : "Paused; tap to follow new lines")
                Button { copy(buffer.text()) } label: { Image(systemName: "doc.on.doc") }
                    .help("Copy all").accessibilityLabel("Copy all lines")
                Button { buffer.clear() } label: { Image(systemName: "trash") }
                    .help("Clear").accessibilityLabel("Clear the log")
            }
            .buttonStyle(.borderless)
            .foregroundStyle(Palette.gold)
            .padding(.horizontal, 12).padding(.bottom, 8)

            ScrollViewReader { proxy in
                ScrollView([.vertical]) {
                    LazyVStack(alignment: .leading, spacing: 1) {
                        if shown.isEmpty {
                            Text(emptyText).foregroundStyle(.gray).padding(.top, 8)
                        }
                        ForEach(shown) { line in
                            Text(Self.render(line))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .id(line.id)
                        }
                    }
                    .font(.system(size: 11, design: .monospaced))
                    .textSelection(.enabled)
                    .padding(8)
                }
                .background(Color.black)
                .onChange(of: buffer.lines.last?.id) { _, last in
                    guard follow, let last else { return }
                    proxy.scrollTo(last, anchor: .bottom)
                }
                .onAppear { if let last = shown.last?.id { proxy.scrollTo(last, anchor: .bottom) } }
            }
            Text("\(buffer.lines.count) lines").font(.system(size: 10, design: .monospaced)).foregroundStyle(.gray)
                .frame(maxWidth: .infinity, alignment: .trailing).padding(.horizontal, 12).padding(.vertical, 4)
        }
    }

    private static let time: DateFormatter = {
        let f = DateFormatter(); f.dateFormat = "HH:mm:ss.SSS"; return f
    }()

    private static func render(_ line: LogLine) -> AttributedString {
        var stamp = AttributedString(time.string(from: line.date) + " ")
        stamp.foregroundColor = .gray
        var tag = AttributedString(line.level.tag.padding(toLength: 6, withPad: " ", startingAt: 0))
        tag.foregroundColor = color(line.level)
        var text = AttributedString(line.message)
        text.foregroundColor = line.level >= .warning ? color(line.level) : Color(white: 0.88)
        return stamp + tag + text
    }

    private static func color(_ level: LogLine.Level) -> Color {
        switch level {
        case .error: return Palette.warn
        case .warning: return Palette.gold
        case .info: return Palette.ok
        case .debug, .verbose: return Color(white: 0.55)
        }
    }

    private func copy(_ text: String) {
        #if canImport(UIKit)
        UIPasteboard.general.string = text
        #else
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #endif
    }
}
