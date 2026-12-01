import Foundation
import Observation

/// Whether the host's Raid table is in use (a room started, or a phone or bot seated), as observable state: the PVP
/// TOURNAMENT switch, OPEN REGISTRATION and the relaunch hold read it (`TournamentHost.raidTableInUse`).
///
/// Call (fix4): the room's `started` lives in the shared Kotlin `RaidRoom` behind `RaidRules`, which Observation can't
/// see. Read straight from the rules, a SwiftUI view that last drew during a raid tracked nothing of the table (the
/// `started || …` short-circuited before `players`), so BACK TO LOBBY never redrew it and the switch stayed locked
/// until a relaunch. `TableHost` mirrors the rules into this object at every change it makes (START ROOM, BACK TO
/// LOBBY, a seat taken or freed) and on every game-loop tick, so any view that reads `inUse` redraws when it changes.
@Observable
public final class RaidTableUse {
    /// The rules' `started`, as last mirrored.
    public private(set) var roomStarted = false
    /// Seats taken (phones and bots), as last mirrored.
    public private(set) var seated = 0

    public init() {}

    /// A room started or a seat taken. Both are read every time, so a view tracks both whatever their values.
    public var inUse: Bool {
        let started = roomStarted
        let taken = seated > 0
        return started || taken
    }

    /// Mirror the table: writes only what changed, so an unchanged tick redraws nothing.
    public func update(roomStarted: Bool, seated: Int) {
        if roomStarted != self.roomStarted { self.roomStarted = roomStarted }
        if seated != self.seated { self.seated = seated }
    }
}

/// A seat's hero name on the host (`TablePlayer.deviceName`): the name from the phone's presence metadata
/// (`StreamHub.names`), refreshed on every presence pass.
///
/// Call (fix4): a phone that drops out of presence (force-stopped mid-raid) has no name there any more, and the hub's
/// fallback is its peer-key prefix ("pkAocCgkMD…"), which must never be player-facing. A known hero name is kept; a
/// seat whose hero name was never known (Hello carries none) reads as `PlayerLabel`'s class fallback. The seat card,
/// the phones' party frames and the run record never carry a peer key.
public enum SeatName {
    /// The seat's next name. `current`/`known`: the name it has and whether it came from presence; `presence`: the
    /// hero name presence has for the peer now (nil or empty when it has none); `fallback`: the class label
    /// (`PlayerLabel.name(name: nil, classTitle:)`), used only while no name has ever been known. Never pass a peer key.
    public static func next(current: String, known: Bool, presence: String?, fallback: String) -> (name: String, known: Bool) {
        if let presence, !presence.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return (presence, true) }
        if known, !current.isEmpty { return (current, true) }
        return (fallback, false)
    }
}
