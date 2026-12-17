@_spi(PreviewDataStreams) import DittoSwift
import RRFormat
import SwiftUI
#if os(iOS)
import AVFoundation
#endif

// The host's CLAIM screen (spec project 2, "Lookup"): SCAN a phone's QR (iPad camera), ENTER CODE (typo-safe: the
// check character catches a wrong or swapped character), or SEARCH by character name and time window. A code finds
// its record by its hash (records hold only hashes); MARK CLAIMED writes a `claims` document for this host. Search
// results show the record but can't be claimed: whoever holds the code claims the prize.

struct ClaimView: View {
    let status: DittoStatus
    /// Read when marking (the screen can open before Ditto has started).
    let ditto: () -> Ditto?
    let back: BackPlace
    let onClose: () -> Void

    enum Mode: String, CaseIterable { case scan = "SCAN", code = "ENTER CODE", search = "SEARCH" }

    @State private var mode: Mode
    @State private var typed = ""
    /// The code being looked up (display form) and its hash once worked out.
    @State private var lookup: (code: String, hash: String?)?
    @State private var query = ""
    @State private var window: Window = .today
    @State private var scanError: String?
    @State private var marking = false
    @MainActor private static var autoMarked = false

    enum Window: String, CaseIterable {
        case hour = "1 HOUR", today = "TODAY", week = "7 DAYS", all = "ALL"
        func range(now: Date = Date()) -> (Int64, Int64) {
            let to = Int64(now.timeIntervalSince1970 * 1000) + 60_000
            switch self {
            case .hour: return (to - 3_660_000, to)
            case .today: return (Int64(Calendar.current.startOfDay(for: now).timeIntervalSince1970 * 1000), to)
            case .week: return (to - 7 * 86_400_000, to)
            case .all: return (0, Int64.max)
            }
        }
    }

    init(status: DittoStatus, ditto: @escaping () -> Ditto?, back: BackPlace = .menu, onClose: @escaping () -> Void) {
        self.status = status; self.ditto = ditto; self.back = back; self.onClose = onClose
        #if os(iOS)
        _mode = State(initialValue: ProcessInfo.processInfo.environment["RR_CLAIM_MODE"].flatMap { Mode(rawValue: $0) }
                      ?? (QRScanner.available ? .scan : .code))
        #else
        _mode = State(initialValue: ProcessInfo.processInfo.environment["RR_CLAIM_MODE"].flatMap { Mode(rawValue: $0) } ?? .code)
        #endif
        // Test runs (the physical iPad can't be tapped from the Mac): RR_CLAIM_CODE prefills ENTER CODE, RR_CLAIM_MARK=1
        // marks the first unclaimed hit once, RR_CLAIM_QUERY / RR_CLAIM_WINDOW (1 HOUR, TODAY, 7 DAYS, ALL) fill SEARCH.
        let env = ProcessInfo.processInfo.environment
        if let c = env["RR_CLAIM_CODE"] { _typed = State(initialValue: c) }
        if let q = env["RR_CLAIM_QUERY"] { _query = State(initialValue: q) }
        if let w = env["RR_CLAIM_WINDOW"].flatMap(Window.init(rawValue:)) { _window = State(initialValue: w) }
    }

    private var modes: [Mode] {
        #if os(iOS)
        QRScanner.available ? Mode.allCases : [.code, .search]
        #else
        [.code, .search] // the Mac host: text entry
        #endif
    }

    var body: some View {
        StatsScreen(title: "CLAIM A PRIZE", back: back, onClose: onClose) {
            HStack(spacing: 8) {
                ForEach(modes, id: \.self) { m in ConfigPick(selected: mode == m, title: m.rawValue) { mode = m } }
            }
            switch mode {
            case .scan: scan
            case .code: enter
            case .search: search
            }
        }
        .onAppear { if !typed.isEmpty { typedChanged(typed) } }
    }

    // MARK: Scan

    @ViewBuilder
    private var scan: some View {
        #if os(iOS)
        if lookup == nil {
            Text("Point the camera at the QR code on the player's phone.").font(.px(.caption)).foregroundStyle(Palette.muted)
            QRScanner { text in
                guard let code = Stats.ClaimCode.parse(text) else { scanError = "That QR isn't a Rune Raid prize code."; return }
                scanError = nil
                typed = code
                start(code)
            }
            .frame(height: 360)
            .clipShape(RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(Palette.gold.opacity(0.6), lineWidth: 2))
            if let scanError { Text(scanError).font(.px(.caption, .bold)).foregroundStyle(Palette.warn) }
        } else {
            lookupResult
            PixelButton("SCAN ANOTHER", icon: "qrcode.viewfinder", compact: true) { lookup = nil; typed = "" }
        }
        #else
        EmptyView()
        #endif
    }

    // MARK: Enter code

    @ViewBuilder
    private var enter: some View {
        let t = Stats.ClaimCode.typing(typed)
        Text("Type the code from the player's screen. Codes never use 0, O, 1, I or L, and the last character catches a typo.")
            .font(.px(.caption2)).foregroundStyle(Palette.muted)
        TextField("RR-XXXX-XXXX-XXX", text: $typed)
            .font(.system(size: 28, weight: .bold, design: .monospaced)).foregroundStyle(Palette.gold) // monospaced: 2/8, 5/S stay distinct
            .autocorrectionDisabled()
            #if os(iOS)
            .textInputAutocapitalization(.characters)
            .keyboardType(.asciiCapable)
            #endif
            .padding(.horizontal, 12).padding(.vertical, 10)
            .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 8))
            .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder((t.state == .typo ? Palette.warn : Palette.gold).opacity(0.6), lineWidth: 2))
            .onChange(of: typed) { _, v in typedChanged(v) }
            .accessibilityLabel("Prize code")
        if !t.display.isEmpty {
            // The grouped reading of what was typed, in the code font.
            Text("Reads as \(t.display)").font(.system(size: 18, weight: .bold, design: .monospaced))
                .foregroundStyle(t.state == .typo ? Palette.warn : Palette.text)
                .accessibilityLabel("Reads as \(t.display.map(String.init).joined(separator: " "))")
        }
        Text(typingNote(t)).font(.px(.caption, .bold)).foregroundStyle(t.state == .typo || !t.rejected.isEmpty ? Palette.warn : Palette.muted)
        if t.state == .complete { lookupResult }
    }

    private func typingNote(_ t: Stats.ClaimCode.Typing) -> String {
        var note: String
        switch t.state {
        case .empty: note = "11 characters after RR-."
        case .partial: note = "\(t.body.count) of 11 characters."
        case .complete: note = "Code OK."
        case .typo: note = "This code has a typo: check each character against the player's screen."
        }
        if !t.rejected.isEmpty { note += " Left out \(t.rejected): never used in codes." }
        return note
    }

    /// Keeps what was typed (upper case, never regrouped: `fieldText`) and looks a complete code up.
    private func typedChanged(_ v: String) {
        let field = Stats.ClaimCode.fieldText(v)
        if field != v { typed = field; return }
        let t = Stats.ClaimCode.typing(field)
        if t.state == .complete { start(t.display) } else { lookup = nil }
    }

    private func start(_ code: String) {
        guard lookup?.code != code else { return }
        lookup = (code, nil)
        Task {
            let t0 = DispatchTime.now().uptimeNanoseconds
            let hash = await ClaimHashes.shared.hash(code)
            AppLog.log("stats: lookup code hashed in \(String(format: "%.1f", Double(DispatchTime.now().uptimeNanoseconds - t0) / 1_000_000)) ms")
            if lookup?.code == code { lookup = (code, hash) }
            if let hash, ProcessInfo.processInfo.environment["RR_CLAIM_MARK"] == "1", !Self.autoMarked {
                // Test runs: wait up to 20 s for the record to sync, then mark it (once per launch).
                for _ in 0..<40 {
                    if let hit = status.statsRules?.lookup(codeHash: hash, status.statsData).first {
                        Self.autoMarked = true
                        if hit.claim == .unclaimed { AppLog.log("stats: RR_CLAIM_MARK marking \(hit.recordID)"); mark(hit) }
                        else { AppLog.log("stats: RR_CLAIM_MARK: \(hit.recordID) already \(StatsText.claim(hit.claim, hit.claims))") }
                        break
                    }
                    try? await Task.sleep(nanoseconds: 500_000_000)
                }
            }
        }
    }

    @ViewBuilder
    private var lookupResult: some View {
        if let lookup {
            if let hash = lookup.hash {
                let data = status.statsData // read first, so the view follows every sync
                let hits = status.statsRules?.lookup(codeHash: hash, data) ?? []
                if hits.isEmpty {
                    ConfigSection(title: "NO RECORD") {
                        Text("No saved run or Arena match holds \(lookup.code) (yet). If it just ended, wait a moment for the record to sync, or search by character name.")
                            .font(.px(.callout)).foregroundStyle(Palette.text)
                    }
                }
                ForEach(hits) { hit in
                    HitCard(hit: hit, claimable: true, marking: marking) { mark(hit) }
                }
            } else {
                Text("Checking \(lookup.code)…").font(.px(.callout)).foregroundStyle(Palette.muted)
            }
        }
    }

    private func mark(_ hit: StatsHit) {
        guard let ditto = ditto(), let hash = hit.codeHash else {
            AppLog.log("stats: can't mark \(hit.recordID) claimed: Ditto isn't running yet", level: .error)
            return
        }
        marking = true
        let record = Stats.ClaimRecord(codeHash: hash, kind: hit.kind, recordId: hit.recordID, hostCode: DeviceCode.current,
                                       claimedAtMs: Int64(Date().timeIntervalSince1970 * 1000))
        StatsSync.markClaimed(record, ditto: ditto) { _ in Task { @MainActor in marking = false } }
    }

    // MARK: Search

    @ViewBuilder
    private var search: some View {
        Text("Find a run or Arena match by character name and when it was played. To claim, ask for the code.")
            .font(.px(.caption2)).foregroundStyle(Palette.muted)
        ConfigTextField(label: "CHARACTER NAME", prompt: "Mira (blank = everyone)", text: $query)
        HStack(spacing: 8) {
            ForEach(Window.allCases, id: \.self) { w in ConfigPick(selected: window == w, title: w.rawValue) { window = w } }
        }
        let (from, to) = window.range()
        let data = status.statsData // read first, so the view follows every sync
        let hits = status.statsRules?.search(name: query, fromMs: from, toMs: to, data) ?? []
        Text("\(NumberText.grouped(hits.count)) found").font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
        ForEach(hits.prefix(50)) { hit in HitCard(hit: hit, claimable: false, marking: false) {} }
    }
}

/// One record a code or search found: event, table, team, time, difficulty, the character's numbers and the claim state.
struct HitCard: View {
    let hit: StatsHit
    let claimable: Bool
    let marking: Bool
    let onMark: () -> Void

    var body: some View {
        let arena = hit.kind == .arena
        ConfigSection(title: arena ? "ARENA MATCH · \(StatsText.outcome(hit.outcome))" : "RAID · \(StatsText.outcome(hit.outcome))") {
            HStack(spacing: 12) {
                PortraitBadge(id: hit.portraitID, size: 56)
                VStack(alignment: .leading, spacing: 2) {
                    Text(hit.characterName).font(.px(size: 22, .heavy)).foregroundStyle(Palette.text)
                    Text(hit.classID.capitalized).font(.px(.caption)).foregroundStyle(Palette.muted)
                }
            }
            grid
            claimLine
        }
    }

    private var grid: some View {
        let arena = hit.kind == .arena
        var rows: [(String, String)] = [
            ("EVENT", hit.eventName ?? "none"),
            ("WHEN", StatsText.when(hit.playedAtMs)),
        ]
        if arena {
            rows += [("VS", hit.opponentName), ("DAMAGE", NumberText.grouped(hit.damage)), ("HP LEFT", NumberText.grouped(hit.hpLeft))]
        } else {
            rows += [("TABLE", hit.tableLabel.isEmpty ? "#\(hit.hostCode)" : "\(hit.tableLabel) · #\(hit.hostCode)"),
                     ("TEAM", StatsText.team(hit.team)), ("DIFFICULTY", StatsText.difficulty(hit.difficulty)),
                     ("SCORE", NumberText.grouped(hit.score)), ("DAMAGE", NumberText.grouped(hit.damage)),
                     ("HEALING", NumberText.grouped(hit.healing)), ("SAVES", NumberText.grouped(hit.saves))]
        }
        return VStack(alignment: .leading, spacing: 4) {
            ForEach(rows, id: \.0) { r in
                HStack(alignment: .firstTextBaseline) {
                    Text(r.0).font(.px(.caption, .bold)).foregroundStyle(Palette.muted).frame(width: 96, alignment: .leading)
                    Text(r.1).font(.px(.callout, .bold)).foregroundStyle(Palette.text)
                }
            }
            if hit.hasBots { Text("Bots played: not ranked.").font(.px(.caption2, .bold)).foregroundStyle(Palette.warn) }
        }
    }

    @ViewBuilder
    private var claimLine: some View {
        let color: Color = hit.claim == .unclaimed ? Palette.ok : (hit.claim == .claimedTwice ? Palette.blood : Palette.warn)
        Text(StatsText.claim(hit.claim, hit.claims)).font(.px(size: hit.claim == .unclaimed ? 18 : 16, .heavy)).foregroundStyle(color)
        if claimable {
            if hit.claim == .unclaimed {
                PixelButton(marking ? "MARKING…" : "MARK CLAIMED", icon: "checkmark.seal.fill", action: onMark).disabled(marking)
            } else {
                Text("Already claimed: don't give a second prize.").font(.px(.caption, .bold)).foregroundStyle(Palette.warn)
            }
        }
    }
}

#if os(iOS)
/// The iPad camera reading QR codes (AVFoundation metadata output). Calls `onCode` with each new QR string.
struct QRScanner: UIViewControllerRepresentable {
    let onCode: (String) -> Void

    private static var camera: AVCaptureDevice? {
        AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
            ?? AVCaptureDevice.default(for: .video)
    }

    static var available: Bool { camera != nil }

    func makeUIViewController(context: Context) -> ScannerController {
        let c = ScannerController()
        c.onCode = onCode
        return c
    }

    func updateUIViewController(_ c: ScannerController, context: Context) { c.onCode = onCode }

    final class ScannerController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        var onCode: ((String) -> Void)?
        private let session = AVCaptureSession()
        // Controllers can overlap while SwiftUI replaces the scan view. Order camera ownership
        // changes across instances as well as across appearances of one controller.
        private static let captureQueue = DispatchQueue(label: "Kinbrava.prize-camera")
        private var visible = false
        private var configured = false
        private var last: (String, Date)?
        private let label = UILabel()

        private final class CameraView: UIView {
            override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
            var preview: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
        }
        private let cameraView = CameraView()

        override func loadView() { view = cameraView }

        override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .black
            cameraView.preview.videoGravity = .resizeAspectFill
            label.textColor = .white
            label.numberOfLines = 0
            label.textAlignment = .center
            label.frame = view.bounds.insetBy(dx: 20, dy: 20)
            label.autoresizingMask = [.flexibleWidth, .flexibleHeight]
            view.addSubview(label)
            let center = NotificationCenter.default
            center.addObserver(self, selector: #selector(activate), name: UIApplication.didBecomeActiveNotification, object: nil)
            center.addObserver(self, selector: #selector(interrupted), name: AVCaptureSession.wasInterruptedNotification, object: session)
            center.addObserver(self, selector: #selector(activate), name: AVCaptureSession.interruptionEndedNotification, object: session)
            center.addObserver(self, selector: #selector(failed(_:)), name: AVCaptureSession.runtimeErrorNotification, object: session)
        }

        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            visible = true
            activate()
        }

        @objc private func activate() {
            if !Thread.isMainThread { DispatchQueue.main.async { [weak self] in self?.activate() }; return }
            guard visible else { return }
            switch AVCaptureDevice.authorizationStatus(for: .video) {
            case .authorized: startCamera()
            case .notDetermined:
                label.text = "Waiting for camera access…"
                AVCaptureDevice.requestAccess(for: .video) { [weak self] _ in
                    DispatchQueue.main.async { self?.activate() }
                }
            default:
                label.text = "Allow camera access for Kinbrava Mesh Host in Settings, or use ENTER CODE."
            }
        }

        private func startCamera() {
            if !configured {
                guard let camera = QRScanner.camera, let input = try? AVCaptureDeviceInput(device: camera),
                      session.canAddInput(input) else { label.text = "Camera unavailable. Use ENTER CODE."; return }
                session.beginConfiguration()
                session.addInput(input)
                let output = AVCaptureMetadataOutput()
                guard session.canAddOutput(output) else {
                    session.removeInput(input)
                    session.commitConfiguration()
                    label.text = "QR scanning unavailable. Use ENTER CODE."
                    return
                }
                session.addOutput(output)
                guard output.availableMetadataObjectTypes.contains(.qr) else {
                    session.removeOutput(output)
                    session.removeInput(input)
                    session.commitConfiguration()
                    label.text = "QR scanning unavailable. Use ENTER CODE."
                    return
                }
                output.setMetadataObjectsDelegate(self, queue: .main)
                output.metadataObjectTypes = [.qr]
                if session.isMultitaskingCameraAccessSupported { session.isMultitaskingCameraAccessEnabled = true }
                session.commitConfiguration()
                cameraView.preview.session = session
                view.setNeedsLayout()
                configured = true
            }
            let session = session
            Self.captureQueue.async { [weak self] in
                if !session.isRunning { session.startRunning() }
                DispatchQueue.main.async {
                    guard let self, self.visible else { return }
                    if session.isInterrupted { self.interrupted(); return }
                    self.label.text = session.isRunning ? nil : "Camera could not start. Reopen SCAN or use ENTER CODE."
                    AppLog.log("prize camera: running=\(session.isRunning) previewing=\(self.cameraView.preview.isPreviewing)")
                }
            }
        }

        @objc private func interrupted() {
            DispatchQueue.main.async { [weak self] in
                guard let self, self.session.isInterrupted else { return }
                self.label.text = "Camera paused. Return to the host in full screen or use ENTER CODE."
            }
        }

        @objc private func failed(_ notification: Notification) {
            let error = notification.userInfo?[AVCaptureSessionErrorKey] as? NSError
            DispatchQueue.main.async { [weak self] in
                guard let self, self.visible else { return }
                if error?.code == AVError.mediaServicesWereReset.rawValue { self.activate(); return }
                self.label.text = "Camera stopped. Reopen SCAN or use ENTER CODE."
                AppLog.log("prize camera: capture error \(error?.code ?? 0)", level: .error)
            }
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            if let connection = cameraView.preview.connection, connection.isVideoRotationAngleSupported(rotationAngle) {
                connection.videoRotationAngle = rotationAngle
            }
        }

        /// The preview follows the iPad's interface orientation (the back camera's sensor is landscape-right).
        private var rotationAngle: CGFloat {
            switch view.window?.windowScene?.effectiveGeometry.interfaceOrientation ?? .portrait {
            case .landscapeLeft: 180
            case .landscapeRight: 0
            case .portraitUpsideDown: 270
            default: 90
            }
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            let session = session
            visible = false
            Self.captureQueue.async { if session.isRunning { session.stopRunning() } }
        }

        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard let text = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue else { return }
            if let last, last.0 == text, Date().timeIntervalSince(last.1) < 2 { return }
            last = (text, Date())
            onCode?(text)
        }
    }
}
#endif
