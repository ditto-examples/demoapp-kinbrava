import Foundation
import RRSfx

// SOUND (game sound spec section 3): Master, Music, Effects 0…100 in steps of 10, and SOUND ON/OFF, per device, saved
// with System Configuration and applied live. Thin facade over the shared cpp/sfx rules (defaults, step, parsing, words); Codable stays
// Swift. Kotlin's `SoundSettings.kt` (android/core) is the same facade. Launch switches `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` win for one launch, never saved.

/// A slider on the SOUND section.
public enum SoundSlider: Sendable, Equatable, CaseIterable { case master, music, effects }

public struct SoundSettings: Codable, Equatable, Sendable {
    public var on: Bool
    public var master: Int
    public var music: Int
    public var effects: Int

    public init(on: Bool = true, master: Int = Int(RRSFX_DEFAULT_MASTER), music: Int = Int(RRSFX_DEFAULT_MUSIC),
                effects: Int = Int(RRSFX_DEFAULT_EFFECTS)) {
        self.on = on; self.master = master; self.music = music; self.effects = effects
    }

    /// Each field read on its own: a missing or bad one (wrong type, out of 0…100) is its default.
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = SoundSettings()
        func pct(_ k: CodingKeys, _ fallback: Int) -> Int {
            guard let v = (try? c.decodeIfPresent(Int.self, forKey: k)) ?? nil, let v32 = Int32(exactly: v),
                  rrsfx_pct_valid(v32) else { return fallback }
            return v
        }
        on = ((try? c.decodeIfPresent(Bool.self, forKey: .on)) ?? nil) ?? d.on
        master = pct(.master, d.master)
        music = pct(.music, d.music)
        effects = pct(.effects, d.effects)
    }

    /// A sting will be heard: SOUND on and Master and Music above 0 (stings follow Master × Music). YOU'RE UP plays the
    /// system sound otherwise.
    public var stingAudible: Bool { rrsfx_sting_audible(on, Int32(clamping: master), Int32(clamping: music)) }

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
        let v = Int(rrsfx_slider_step(Int32(clamping: value(slider)), Int32(clamping: delta)))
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
            switch rrsfx_parse_on(sound) {
            case 1: s.on = true
            case 0: s.on = false
            default: log("sound switch ignored: RR_SOUND=\(sound)")
            }
        }
        func pct(_ raw: String?, _ name: String) -> Int? {
            guard let raw else { return nil }
            let v = rrsfx_parse_pct(raw)
            guard v >= 0 else {
                log("sound switch ignored: \(name)=\(raw)")
                return nil
            }
            return Int(v)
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

/// One press on the SOUND section: the field the user touched and its new value. A store applies it per field
/// (`SettingsStore.setSound`), so a launch switch on a field nobody touched is never saved. Kotlin twin: `SoundChange`.
public enum SoundChange: Equatable, Sendable {
    case on(Bool)
    case slider(SoundSlider, Int)

    /// `s` with this field set; every other field as it was.
    public func applied(to s: SoundSettings) -> SoundSettings {
        var r = s
        switch self {
        case .on(let on): r.on = on
        case .slider(.master, let v): r.master = v
        case .slider(.music, let v): r.music = v
        case .slider(.effects, let v): r.effects = v
        }
        return r
    }
}

public extension SoundSettings {
    /// One − or + on a slider as a press: the slider stepped from this (the value shown).
    func steppedChange(_ slider: SoundSlider, by delta: Int) -> SoundChange {
        .slider(slider, stepped(slider, by: delta).value(slider))
    }
}

/// The SOUND section's words, read from the shared rules (`rrsfx_word`, `rrsfx_row`).
public enum SoundText {
    public static let section = word(RRSFX_WORD_SECTION)
    public static let on = word(RRSFX_WORD_ON)
    public static let off = word(RRSFX_WORD_OFF)
    public static let master = word(RRSFX_WORD_MASTER)
    public static let music = word(RRSFX_WORD_MUSIC)
    public static let effects = word(RRSFX_WORD_EFFECTS)
    public static let footer = word(RRSFX_WORD_FOOTER)
    public static func row(_ name: String, _ pct: Int) -> String {
        let p = Int32(clamping: pct)
        let n = Int(rrsfx_row(name, p, nil, 0))
        var buf = [CChar](repeating: 0, count: n + 1)
        _ = rrsfx_row(name, p, &buf, Int32(buf.count))
        return String(cString: buf)
    }
    private static func word(_ which: Int32) -> String { String(cString: rrsfx_word(which)) }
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
