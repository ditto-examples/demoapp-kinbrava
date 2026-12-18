import AVFoundation
import Foundation
import os
import RRFormat
import RRFx
import RRSfx
#if canImport(UIKit)
import UIKit
#endif

/// Game sound on Apple (game sound plan 3): a thin AVAudioEngine player for the shared C++ Director (`SoundDirector`,
/// `cpp/sfx`). The screens say what happened (`music`, `fx`, `cue`, `apply`); the Director decides every start, gain, fade,
/// duck and stop; this only carries the commands out. Keeps no rules.
///
/// - 6 one-shot nodes for effects, UI and stings (a voice per node; when all are busy the oldest is reused), their
///   buffers decoded once in `start()` into the main mixer's format, so a hit never decodes.
/// - 2 music nodes for crossfades; each track is its `AVAudioFile` scheduled back to back (two segments queued, one more
///   on each `.dataConsumed`), never one decoded buffer.
/// - iOS: session `.ambient` (mixes with the user's audio, obeys the silent switch); while other audio plays
///   (`secondaryAudioShouldBeSilencedHint`) the Director silences the music. macOS has no session.
/// - A 30 Hz timer ticks the Director only while it is busy (a fade or duck).
@MainActor
public final class SoundPlayer {
    /// The apps' player; `start()` it once at launch.
    public static let shared = SoundPlayer()

    /// `RR_SOUND_LOG=1`: every command as "SOUND start v3 sfx.hit.fire g=0.41" (os_log category `sound`).
    public var log = false
    /// Tests: where a cue's file is (nil = missing). Read in `start()`.
    var urlOverride: ((String) -> URL?)?

    private let offline: Bool
    private let director = SoundDirector()
    private let engine = AVAudioEngine()
    private let logger = Logger(subsystem: "com.ditto.runeraid", category: "sound")
    private var started = false
    /// The music a screen asked for before `start()` (the views appear before the launch task runs); played by `start()`,
    /// after the settings, so a launch with SOUND OFF starts nothing.
    private var pendingMusic: MusicChoice?

    private struct Shot {
        let node = AVAudioPlayerNode()
        var voice = -1
        var endsAt: Double = 0 // seconds, the player clock
        var startedAt: Double = 0
    }
    private struct Track {
        let node = AVAudioPlayerNode()
        var voice = -1
        var file: AVAudioFile?
    }
    private var shots: [Shot] = (0..<Int(RRSFX_MAX_VOICES)).map { _ in Shot() }
    private var tracks: [Track] = [Track(), Track()]
    private var buffers: [String: AVAudioPCMBuffer] = [:]
    private var timer: Timer?
    private var observers: [NSObjectProtocol] = []
    /// Tests: an offline clock that only `tickForTest` moves.
    private var testClockMs: Int64 = 0

    public init(offline: Bool = false) {
        self.offline = offline
        if offline {
            let format = AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 2)!
            do { try engine.enableManualRenderingMode(.offline, format: format, maximumFrameCount: 4096) } catch {
                logger.error("SOUND offline mode failed: \(error.localizedDescription, privacy: .public)")
            }
        }
    }

    /// Where a cue's file is in RRNet's bundle: `Sound/<id>.m4a` (music, stings) or `.caf` (effects, UI).
    public static func url(forCue id: String) -> URL? {
        Bundle.module.url(forResource: id, withExtension: "m4a", subdirectory: "Sound")
            ?? Bundle.module.url(forResource: id, withExtension: "caf", subdirectory: "Sound")
    }

    // MARK: Start

    /// The session (iOS `.ambient`), the effect buffers, the engine. Once; later calls do nothing.
    public func start() {
        guard !started else { return }
        started = true
        Tap.play = { SoundPlayer.shared.cue($0) } // button clicks play on release (`Tap.sound`)
        #if os(iOS)
        if !offline {
            let session = AVAudioSession.sharedInstance()
            do { try session.setCategory(.ambient, mode: .default, options: []) } catch {
                logger.error("SOUND session category failed: \(error.localizedDescription, privacy: .public)")
            }
            try? session.setActive(true)
        }
        #endif
        let mixFormat = engine.mainMixerNode.outputFormat(forBus: 0)
        var musicFormat: AVAudioFormat?
        for id in SoundDirector.cueIDs {
            guard let url = fileURL(id) else {
                logger.error("SOUND no file for \(id, privacy: .public)")
                continue
            }
            if id.hasPrefix("music.") {
                if musicFormat == nil { musicFormat = (try? AVAudioFile(forReading: url))?.processingFormat }
                continue
            }
            if let b = Self.decode(url, to: mixFormat) { buffers[id] = b } else {
                logger.error("SOUND could not decode \(id, privacy: .public)")
            }
        }
        for s in shots {
            engine.attach(s.node)
            engine.connect(s.node, to: engine.mainMixerNode, format: mixFormat)
        }
        for t in tracks {
            engine.attach(t.node)
            engine.connect(t.node, to: engine.mainMixerNode, format: musicFormat ?? mixFormat)
        }
        startEngine()
        if !offline { observe() }
        if let m = pendingMusic {
            pendingMusic = nil
            director.music(m, now: nowMs())
        }
        pump()
    }

    private func fileURL(_ id: String) -> URL? { urlOverride.map { $0(id) } ?? Self.url(forCue: id) }

    private static func decode(_ url: URL, to format: AVAudioFormat) -> AVAudioPCMBuffer? {
        guard let file = try? AVAudioFile(forReading: url),
              let raw = AVAudioPCMBuffer(pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length)),
              (try? file.read(into: raw)) != nil else { return nil }
        if raw.format == format { return raw }
        guard let converter = AVAudioConverter(from: raw.format, to: format) else { return nil }
        let ratio = format.sampleRate / raw.format.sampleRate
        let capacity = AVAudioFrameCount(Double(raw.frameLength) * ratio) + 1024
        guard let out = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: capacity) else { return nil }
        var fed = false
        var error: NSError?
        let status = converter.convert(to: out, error: &error) { _, inputStatus in
            if fed { inputStatus.pointee = .endOfStream; return nil }
            fed = true
            inputStatus.pointee = .haveData
            return raw
        }
        return status == .error ? nil : out
    }

    private func startEngine() {
        guard !engine.isRunning else { return }
        engine.prepare()
        do { try engine.start() } catch {
            logger.error("SOUND engine start failed: \(error.localizedDescription, privacy: .public)")
        }
    }

    // MARK: What happened

    /// YOU'RE UP's sting will be heard (started, SOUND on, Master and Music above 0, the engine running and the sting
    /// decoded); else the call plays the system sound, so a stopped engine never leaves the call silent.
    public var stingAudible: Bool { started && settings.stingAudible && engine.isRunning && buffers["sting.youre_up"] != nil }
    private var settings = SoundSettings()

    public func apply(_ s: SoundSettings) {
        settings = s
        director.settings(s, now: nowMs())
        pump()
    }

    public func music(_ c: MusicChoice) {
        guard started else { pendingMusic = c; return }
        director.music(c, now: nowMs())
        pump()
    }

    /// One effect event from the duel's `FxEngine.soundSink`.
    public func fx(_ e: rrfx_event) {
        guard started else { return }
        director.fx(kind: e.kind, element: e.element, weakness: e.weakness, popOnly: e.pop_only, now: nowMs())
        pump()
    }

    /// Raid moments (`RaidHostSound` on the host, `RaidSoundFeed` on a phone), in order.
    public func raid(_ moments: [RaidMoment]) {
        guard started, !moments.isEmpty else { return }
        let now = nowMs()
        for m in moments { director.raid(m, now: now) }
        pump()
    }

    /// A UI, card or sting cue by id ("ui.tap"); an unknown id does nothing.
    public func cue(_ id: String) {
        guard started else { return }
        director.cue(id, now: nowMs())
        pump()
    }

    // MARK: Carrying out

    private func nowMs() -> Int64 {
        offline ? testClockMs : Int64(ProcessInfo.processInfo.systemUptime * 1000)
    }

    private func pump() {
        guard started else { return } // before start(): the settings wait in the Director
        for c in director.drain() { run(c) }
        if director.busy {
            if timer == nil, !offline {
                let t = Timer(timeInterval: 1.0 / 30.0, repeats: true) { [weak self] _ in
                    MainActor.assumeIsolated { self?.onTimer() }
                }
                RunLoop.main.add(t, forMode: .common)
                timer = t
            }
        } else {
            timer?.invalidate()
            timer = nil
        }
    }

    private func onTimer() {
        director.tick(now: nowMs())
        pump()
    }

    private func run(_ c: SoundCommand) {
        if log {
            let what = c.cueID.map { " \($0)" } ?? ""
            let line = String(format: "SOUND %@ v%d%@ g=%.2f", Self.opWord(c.op), c.voice, what, c.gain)
            logger.log("\(line, privacy: .public)")
        }
        switch c.op {
        case .start:
            guard let id = c.cueID else { return }
            if c.loop { startTrack(id, voice: c.voice, gain: c.gain) } else { startShot(id, voice: c.voice, gain: c.gain) }
        case .gain:
            if let i = shots.firstIndex(where: { $0.voice == c.voice }) { shots[i].node.volume = c.gain }
            if let i = tracks.firstIndex(where: { $0.voice == c.voice }) { tracks[i].node.volume = c.gain }
        case .stop:
            if let i = shots.firstIndex(where: { $0.voice == c.voice }) { shots[i].node.stop(); shots[i].voice = -1 }
            if let i = tracks.firstIndex(where: { $0.voice == c.voice }) { stopTrack(i) }
        case .stopAll:
            for i in shots.indices { shots[i].node.stop(); shots[i].voice = -1 }
            for i in tracks.indices { stopTrack(i) }
        }
    }

    private static func opWord(_ op: SoundCommand.Op) -> String {
        switch op {
        case .start: "start"
        case .gain: "gain"
        case .stop: "stop"
        case .stopAll: "stopAll"
        }
    }

    private func startShot(_ id: String, voice: Int, gain: Float) {
        guard let buffer = buffers[id] else {
            logger.error("SOUND skipped \(id, privacy: .public): no buffer")
            return
        }
        let now = Double(nowMs()) / 1000
        // A free node, else the one that started first.
        let i = shots.indices.first { shots[$0].voice < 0 || shots[$0].endsAt <= now }
            ?? shots.indices.min { shots[$0].startedAt < shots[$1].startedAt }!
        shots[i].voice = voice
        shots[i].startedAt = now
        shots[i].endsAt = now + Double(buffer.frameLength) / buffer.format.sampleRate
        let node = shots[i].node
        node.volume = gain
        guard engine.isRunning || offline else { return }
        node.scheduleBuffer(buffer, at: nil, options: .interrupts, completionHandler: nil)
        if !node.isPlaying { node.play() }
    }

    private func startTrack(_ id: String, voice: Int, gain: Float) {
        guard let i = tracks.indices.first(where: { tracks[$0].voice < 0 }) ?? tracks.indices.first else { return }
        stopTrack(i)
        guard let url = fileURL(id), let file = try? AVAudioFile(forReading: url) else {
            logger.error("SOUND skipped \(id, privacy: .public): no file")
            return
        }
        tracks[i].voice = voice
        tracks[i].file = file
        tracks[i].node.volume = gain
        guard engine.isRunning || offline else { return }
        scheduleSegment(i, voice: voice)
        scheduleSegment(i, voice: voice)
        tracks[i].node.play()
    }

    /// One more pass of the track; when it has been consumed, the next is queued (two always waiting: a gapless loop).
    private func scheduleSegment(_ i: Int, voice: Int) {
        guard tracks[i].voice == voice, let file = tracks[i].file else { return }
        tracks[i].node.scheduleFile(file, at: nil, completionCallbackType: .dataConsumed) { [weak self] _ in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { self?.scheduleSegment(i, voice: voice) }
            }
        }
    }

    private func stopTrack(_ i: Int) {
        tracks[i].voice = -1 // first, so the stop's completion callbacks schedule nothing more
        tracks[i].node.stop()
        tracks[i].file = nil
    }

    // MARK: Lifecycle

    /// The engine lost its voices (restarted after a configuration change, an interruption, the background): stop every
    /// node and let the Director start the current track again.
    private func recover() {
        for i in shots.indices { shots[i].node.stop(); shots[i].voice = -1 }
        for i in tracks.indices { stopTrack(i) }
        startEngine()
        director.resume(now: nowMs())
        pump()
    }

    private func observe() {
        let center = NotificationCenter.default
        func on(_ name: Notification.Name, _ object: Any? = nil, _ body: @escaping @MainActor (Notification) -> Void) {
            observers.append(center.addObserver(forName: name, object: object, queue: .main) { n in
                MainActor.assumeIsolated { body(n) }
            })
        }
        on(.AVAudioEngineConfigurationChange, engine) { [weak self] _ in self?.recover() }
        #if os(iOS)
        let session = AVAudioSession.sharedInstance()
        director.otherAudio(session.secondaryAudioShouldBeSilencedHint, now: nowMs())
        pump()
        on(AVAudioSession.silenceSecondaryAudioHintNotification) { [weak self] n in
            guard let self else { return }
            let raw = n.userInfo?[AVAudioSessionSilenceSecondaryAudioHintTypeKey] as? UInt
            let begin = raw.flatMap(AVAudioSession.SilenceSecondaryAudioHintType.init(rawValue:)) == .begin
            director.otherAudio(begin, now: nowMs())
            pump()
        }
        on(AVAudioSession.interruptionNotification) { [weak self] n in
            let raw = n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            if raw.flatMap(AVAudioSession.InterruptionType.init(rawValue:)) == .ended { self?.recover() }
        }
        on(UIApplication.didEnterBackgroundNotification) { [weak self] _ in self?.engine.pause() }
        on(UIApplication.willEnterForegroundNotification) { [weak self] _ in
            guard let self else { return }
            try? AVAudioSession.sharedInstance().setActive(true)
            director.otherAudio(AVAudioSession.sharedInstance().secondaryAudioShouldBeSilencedHint, now: nowMs())
            recover()
        }
        #endif
    }

    // MARK: Tests

    /// Offline only: moves the test clock and ticks the Director.
    func tickForTest(advanceMs: Int64) {
        testClockMs += advanceMs
        director.tick(now: testClockMs)
        pump()
    }

    /// Stops the engine, as an interruption that never ended or a failed start leaves it.
    func stopEngineForTest() { engine.stop() }

    /// Offline only: renders that long and returns the left channel's samples.
    func renderOffline(milliseconds: Int) -> [Float] {
        guard offline, engine.isInManualRenderingMode else { return [] }
        let format = engine.manualRenderingFormat
        var left = Int(format.sampleRate) * milliseconds / 1000
        var out: [Float] = []
        guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: engine.manualRenderingMaximumFrameCount) else { return [] }
        while left > 0 {
            let n = AVAudioFrameCount(min(left, Int(buffer.frameCapacity)))
            guard (try? engine.renderOffline(n, to: buffer)) == .success, let ch = buffer.floatChannelData else { break }
            out.append(contentsOf: UnsafeBufferPointer(start: ch[0], count: Int(buffer.frameLength)))
            left -= Int(n)
        }
        return out
    }
}
