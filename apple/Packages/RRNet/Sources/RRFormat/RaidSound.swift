import Foundation
import RRProto
import RRSfx

// Raid sound moments on Apple: thin Swift faces on the shared C++ detectors (`cpp/sfx`, the RRSfx target) through its C
// header only. The host reads one rules event at a time (stateless); a phone feeds its own feedback messages and State
// to one `rrsfx_raid_phone`. Nothing here decides what makes a sound. A moment goes to `SoundDirector.raid`.

/// One Raid sound moment (`rrsfx_raid_cue`): `kind` is `RRSFX_RAID_*`, `element` is `RRFX_ELEMENT_*`.
public struct RaidMoment: Equatable, Sendable {
    public let kind: Int32
    public let element: Int32
    public let weakness: Bool
    public init(kind: Int32, element: Int32 = 0, weakness: Bool = false) {
        self.kind = kind; self.element = element; self.weakness = weakness
    }
}

private func moments(_ buffer: [rrsfx_raid_cue], total: Int32) -> [RaidMoment] {
    let n = min(Int(total), buffer.count)
    guard n > 0 else { return [] }
    return (0..<n).map { RaidMoment(kind: buffer[$0].kind, element: buffer[$0].element, weakness: buffer[$0].weakness) }
}

/// The host's moments for one rules event (stateless; host bots included).
public enum RaidHostSound {
    public static func moments(_ e: rrsfx_host_event) -> [RaidMoment] {
        var event = e
        var out = [rrsfx_raid_cue](repeating: rrsfx_raid_cue(), count: Int(RRSFX_RAID_MAX_CUES))
        let total = out.withUnsafeMutableBufferPointer { rrsfx_raid_host(&event, $0.baseAddress, Int32($0.count)) }
        return RRFormat.moments(out, total: total)
    }

    /// The `RRSFX_HOST_*` number of a rules event's "type" string; -1 when it has no moment.
    public static func type(_ rulesName: String) -> Int32 { rrsfx_host_type(rulesName) }

    /// An element's number (`RRFX_ELEMENT_*`) by its lowercase rules name; unknown or "none" is 0.
    public static func element(_ name: String) -> Int32 { rrsfx_element_from(name) }
}

/// The phone's own hero's moments: owns one `rrsfx_raid_phone`. Not thread-safe: use from one thread.
public final class RaidSoundFeed {
    private let phone: OpaquePointer
    private var out = [rrsfx_raid_cue](repeating: rrsfx_raid_cue(), count: Int(RRSFX_RAID_MAX_CUES))

    public init() {
        guard let p = rrsfx_raid_phone_new() else { fatalError("rrsfx_raid_phone_new: out of memory") }
        phone = p
    }

    deinit { rrsfx_raid_phone_free(phone) }

    public func reset() { rrsfx_raid_phone_reset(phone) }

    private func run(_ body: (UnsafeMutablePointer<rrsfx_raid_cue>?, Int32) -> Int32) -> [RaidMoment] {
        let total = out.withUnsafeMutableBufferPointer { body($0.baseAddress, Int32($0.count)) }
        return RRFormat.moments(out, total: total)
    }

    /// `cardElement` nil (an interrupt or a potion): no moment, the screen played its own cue.
    public func castResult(_ r: RRCastResult, cardElement: Int32?, nowMs: Int64) -> [RaidMoment] {
        guard let element = cardElement else { return [] }
        return run { rrsfx_raid_phone_cast(phone, Int32(r.outcome.rawValue), element, r.weakness, Int32(clamping: r.damage),
                                           Int32(clamping: r.kills), nowMs, $0, $1) }
    }

    public func hurt(_ h: RRHurt, mySlot: Int) -> [RaidMoment] {
        let guardTookIt = h.guardSlot > 0 && Int(h.guardSlot) - 1 != mySlot
        let protected = h.dodged || h.blocked || guardTookIt
        return run { rrsfx_raid_phone_hurt(phone, Int32(clamping: h.damage), protected, $0, $1) }
    }

    public func targeted() -> [RaidMoment] { run { rrsfx_raid_phone_targeted(phone, $0, $1) } }

    public func healed(_ h: RRHealed, mySlot: Int) -> [RaidMoment] {
        let mine = Int(h.fromSlot) == mySlot || Int(h.toSlot) == mySlot
        return run { rrsfx_raid_phone_healed(phone, mine, Int32(clamping: h.amount), $0, $1) }
    }

    public func itemAwarded(mine: Bool) -> [RaidMoment] { run { rrsfx_raid_phone_item(phone, mine, $0, $1) } }

    public func phase(_ p: RRPhaseChange) -> [RaidMoment] {
        run { rrsfx_raid_phone_phase(phone, Int32(p.phase.rawValue), Int32(clamping: p.roomIndex), Int32(p.roomKind.rawValue),
                                     Int32(p.outcome.rawValue), $0, $1) }
    }

    public func roomResults(_ r: RRRoomResults) -> [RaidMoment] {
        run { rrsfx_raid_phone_results(phone, Int32(clamping: r.roomIndex), $0, $1) }
    }

    /// My life comes from `heroes` (the entry whose `slot` is mine); 0 (unspecified) when absent.
    public func state(_ s: RRState, mySlot: Int, nowMs: Int64) -> [RaidMoment] {
        let life = s.heroes.first { Int($0.slot) == mySlot }.map { Int32($0.life.rawValue) } ?? 0
        // The C side clamps to RRSFX_MAX_MONSTERS too; life 0 means an absent hero (not a knock-out).
        let hp = s.monsters.prefix(Int(RRSFX_MAX_MONSTERS)).map { Int32(clamping: $0.hpPct) }
        return run { out, cap in
            hp.withUnsafeBufferPointer {
                rrsfx_raid_phone_state(phone, s.enraged, life, $0.baseAddress, Int32($0.count), nowMs, out, cap)
            }
        }
    }
}
