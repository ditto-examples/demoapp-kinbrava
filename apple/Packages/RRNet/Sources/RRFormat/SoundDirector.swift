import Foundation
import RRSfx

// Game sound on Apple: a thin Swift face on the shared C++17 Director (`cpp/sfx`, the RRSfx target) through its C header
// `rrsfx.h` only. The Director makes every playback decision (which voice starts, at what gain, every fade and duck step,
// sound off, other audio playing) and hands out plain commands; RRNet's `SoundPlayer` carries them out. Nothing here decides.

/// One player command (`rrsfx_command`). `cueID` is the catalog id for `.start` (the file name), nil otherwise.
public struct SoundCommand: Equatable, Sendable {
    public enum Op: Sendable, Equatable { case start, gain, stop, stopAll }
    public let op: Op
    public let voice: Int
    public let cueID: String?
    public let gain: Float
    public let loop: Bool
    public init(op: Op, voice: Int, cueID: String?, gain: Float, loop: Bool) {
        self.op = op; self.voice = voice; self.cueID = cueID; self.gain = gain; self.loop = loop
    }
}

/// Which music plays: a context (`RRSFX_MUSIC_*`) and, for a Raid room, its wing (balance.json's wing id).
public struct MusicChoice: Equatable, Sendable {
    public let context: Int32
    public let wing: String?
    public init(context: Int32, wing: String? = nil) { self.context = context; self.wing = wing }
    public static let menu = MusicChoice(context: RRSFX_MUSIC_MENU)
    public static let arena = MusicChoice(context: RRSFX_MUSIC_ARENA)
    public static let tourneyLobby = MusicChoice(context: RRSFX_MUSIC_TOURNEY_LOBBY)
    public static let tourneyMatch = MusicChoice(context: RRSFX_MUSIC_TOURNEY_MATCH)
    public static let champion = MusicChoice(context: RRSFX_MUSIC_CHAMPION)
    public static func raid(_ wing: String) -> MusicChoice { MusicChoice(context: RRSFX_MUSIC_RAID_WING, wing: wing) }
}

/// Owns one `rrsfx_director` (freed in `deinit`). Not thread-safe: one per player, used from one thread (RRNet: main actor).
/// `now` is the player's own clock in ms.
public final class SoundDirector {
    private let director: OpaquePointer
    private var buffer = [rrsfx_command](repeating: rrsfx_command(), count: 16)

    public init() {
        guard let d = rrsfx_director_new() else { fatalError("rrsfx_director_new: out of memory") }
        director = d
    }

    deinit { rrsfx_director_free(director) }

    /// Sliders 0…100 and SOUND ON/OFF (Task 3 adds the `SoundSettings` overload).
    public func settings(master: Int, music: Int, effects: Int, on: Bool, now: Int64) {
        rrsfx_director_settings(director, Int32(clamping: master), Int32(clamping: music), Int32(clamping: effects), on, now)
    }

    public func otherAudio(_ on: Bool, now: Int64) { rrsfx_director_other_audio(director, on, now) }

    public func music(_ c: MusicChoice, now: Int64) {
        if let wing = c.wing {
            wing.withCString { rrsfx_director_music(director, c.context, $0, now) }
        } else {
            rrsfx_director_music(director, c.context, nil, now)
        }
    }

    public func fx(kind: Int32, element: Int32, weakness: Bool, popOnly: Bool, now: Int64) {
        rrsfx_director_fx(director, kind, element, weakness, popOnly, now)
    }

    /// One Raid moment (`RaidSound.swift`): the Director plays its cues like any other (`rrsfx_director_raid`).
    public func raid(_ m: RaidMoment, now: Int64) {
        rrsfx_director_raid(director, m.kind, m.element, m.weakness, now)
    }

    /// A Ui, Effect or Sting cue by id; an unknown id (or a music cue) does nothing.
    public func cue(_ id: String, now: Int64) {
        let index = rrsfx_cue_index(id)
        guard index >= 0 else { return }
        rrsfx_director_cue(director, index, now)
    }

    public func tick(now: Int64) { rrsfx_director_tick(director, now) }

    /// The player lost every voice (engine restarted): the current track starts again, fading in.
    public func resume(now: Int64) { rrsfx_director_resume(director, now) }

    /// A fade or duck runs: keep ticking.
    public var busy: Bool { rrsfx_director_busy(director) }

    /// Every command since the last drain, in order.
    public func drain() -> [SoundCommand] {
        var out: [SoundCommand] = []
        while true {
            let n = buffer.withUnsafeMutableBufferPointer { rrsfx_director_drain(director, $0.baseAddress, Int32($0.count)) }
            if n <= 0 { break }
            for i in 0..<Int(n) { out.append(Self.command(buffer[i])) }
        }
        return out
    }

    /// Every catalog id, in index order.
    public static let cueIDs: [String] = (0..<rrsfx_cue_count()).compactMap { i in
        var c = rrsfx_cue()
        return rrsfx_cue_at(i, &c) ? String(cString: c.id) : nil
    }

    private static func command(_ c: rrsfx_command) -> SoundCommand {
        let op: SoundCommand.Op
        switch c.op {
        case RRSFX_OP_GAIN: op = .gain
        case RRSFX_OP_STOP: op = .stop
        case RRSFX_OP_STOP_ALL: op = .stopAll
        default: op = .start
        }
        let id = op == .start && c.cue >= 0 && Int(c.cue) < cueIDs.count ? cueIDs[Int(c.cue)] : nil
        return SoundCommand(op: op, voice: Int(c.voice), cueID: id, gain: c.gain, loop: c.loop)
    }
}
