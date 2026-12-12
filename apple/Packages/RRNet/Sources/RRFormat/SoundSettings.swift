import Foundation

// SOUND (game sound spec section 3): Master, Music, Effects 0…100 in steps of 10, and SOUND ON/OFF, per device, saved
// with System Configuration and applied live. Twin of Kotlin's `SoundSettings.kt` (android/core; same names, words and
// test vectors). Launch switches `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` win for one launch, never saved.

/// A slider on the SOUND section.
public enum SoundSlider: Sendable, Equatable, CaseIterable { case master, music, effects }

public struct SoundSettings: Codable, Equatable, Sendable {
    public var on: Bool
    public var master: Int
    public var music: Int
    public var effects: Int

    public init(on: Bool = true, master: Int = 80, music: Int = 60, effects: Int = 80) {
        self.on = on; self.master = master; self.music = music; self.effects = effects
    }

    /// Each field read on its own: a missing or bad one (wrong type, out of 0…100) is its default.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = SoundSettings()
        func pct(_ k: CodingKeys, _ fallback: Int) -> Int {
            guard let v = (try? c.decodeIfPresent(Int.self, forKey: k)) ?? nil, (0...100).contains(v) else { return fallback }
            return v
        }
        on = ((try? c.decodeIfPresent(Bool.self, forKey: .on)) ?? nil) ?? d.on
        master = pct(.master, d.master)
        music = pct(.music, d.music)
        effects = pct(.effects, d.effects)
    }

    /// A sting will be heard: SOUND on and Master and Music above 0 (stings follow Master × Music). YOU'RE UP plays the
    /// system sound otherwise.
    public var stingAudible: Bool { on && master > 0 && music > 0 }

    public func value(_ slider: SoundSlider) -> Int {
        switch slider {
        case .master: master
        case .music: music
        case .effects: effects
        }
    }

    /// One − or + on a slider: ±10 (any delta), clamped to 0…100.
    public func stepped(_ slider: SoundSlider, by delta: Int) -> SoundSettings {
        var s = self
        let v = min(100, max(0, value(slider) + delta))
        switch slider {
        case .master: s.master = v
        case .music: s.music = v
        case .effects: s.effects = v
        }
        return s
    }

    /// The launch switches: `sound` on/off (any case), `music` / `sfx` integers 0…100. Anything else is logged as
    /// "sound switch ignored: RR_MUSIC=abc" and ignored.
    public func withSwitches(sound: String?, music: String?, sfx: String?, log: (String) -> Void) -> SoundSettings {
        var s = self
        if let sound {
            switch sound.trimmingCharacters(in: .whitespaces).lowercased() {
            case "on": s.on = true
            case "off": s.on = false
            default: log("sound switch ignored: RR_SOUND=\(sound)")
            }
        }
        func pct(_ raw: String?, _ name: String) -> Int? {
            guard let raw else { return nil }
            guard let v = Int(raw.trimmingCharacters(in: .whitespaces)), (0...100).contains(v) else {
                log("sound switch ignored: \(name)=\(raw)")
                return nil
            }
            return v
        }
        if let v = pct(music, "RR_MUSIC") { s.music = v }
        if let v = pct(sfx, "RR_SFX") { s.effects = v }
        return s
    }

    /// `RR_SOUND`, `RR_MUSIC`, `RR_SFX` from a launch environment (bad values logged with NSLog).
    public func withSwitches(environment env: [String: String]) -> SoundSettings {
        withSwitches(sound: env["RR_SOUND"], music: env["RR_MUSIC"], sfx: env["RR_SFX"]) { NSLog("%@", $0) }
    }
}

/// The SOUND section's words. Kotlin twin: `SoundText` (same words, pinned by both platforms' tests).
public enum SoundText {
    public static let section = "SOUND"
    public static let on = "ON"
    public static let off = "OFF"
    public static let master = "MASTER"
    public static let music = "MUSIC"
    public static let effects = "EFFECTS"
    public static let footer = "Plays along with your own music and follows the device volume."
    public static func row(_ name: String, _ pct: Int) -> String { "\(name) · \(pct)%" }
    public static func name(_ slider: SoundSlider) -> String {
        switch slider {
        case .master: master
        case .music: music
        case .effects: effects
        }
    }
}

public extension SoundDirector {
    /// The device's SOUND settings.
    func settings(_ s: SoundSettings, now: Int64) {
        settings(master: s.master, music: s.music, effects: s.effects, on: s.on, now: now)
    }
}
