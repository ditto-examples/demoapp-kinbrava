/// The room results screen's CONTINUE (docs/superpowers/specs/2026-11-20-room-results-design.md): one
/// ContinueRoom per room, never a late one (the next room already started) and none for the boss room's
/// results (VICTORY follows). Once sent, the button reads "Waiting for others…" for that room, whatever the
/// host's readiness updates say in the meantime. A new session (Welcome after a reconnect) forgets the send:
/// the host's replayed results say whether it has our CONTINUE. Kotlin twin: `ContinueGate` in android/net.
public struct ContinueGate: Equatable, Sendable {
    /// The room whose results are up (nil = a room is being fought, or the lobby).
    public private(set) var openRoom: Int?
    /// The open results are the boss room's: the raid is won, nothing to continue.
    public private(set) var lastRoom = false
    private var sentRoom = -1
    /// The room the last PhaseChange ROOM started: results for an earlier room are stale.
    private var roomFloor = 0

    public init() {}

    /// Results are on screen (the boss room's included).
    public var open: Bool { openRoom != nil }
    /// Between rooms: results that wait for a CONTINUE (actions are refused by the host meanwhile).
    public var betweenRooms: Bool { openRoom != nil && !lastRoom }
    /// This phone continued (or the host says it did): "Waiting for others…".
    public var waiting: Bool { betweenRooms && sentRoom >= (openRoom ?? .max) }
    /// The CONTINUE button is live.
    public var canContinue: Bool { betweenRooms && sentRoom < (openRoom ?? .min) }

    /// A RoomResults. False (ignored) when it is for a room that is already over.
    @discardableResult
    public mutating func onResults(roomIndex: Int, lastRoom: Bool, mineContinued: Bool) -> Bool {
        guard roomIndex >= roomFloor else { return false }
        openRoom = roomIndex
        self.lastRoom = lastRoom
        if mineContinued { sentRoom = max(sentRoom, roomIndex) }
        return true
    }

    /// A PhaseChange ROOM: a later room closes the results.
    public mutating func onRoomStarted(_ roomIndex: Int) {
        roomFloor = max(roomFloor, roomIndex)
        if let open = openRoom, roomIndex > open { openRoom = nil; lastRoom = false }
    }

    /// A Welcome (a new session with the host).
    public mutating func onWelcome() { sentRoom = -1 }

    /// The lobby or leaving the table: a new raid starts at room 0.
    public mutating func reset() { openRoom = nil; lastRoom = false; sentRoom = -1; roomFloor = 0 }

    /// A CONTINUE tap (a bot's names its `roomIndex`): the room index to send in ContinueRoom, remembered, or
    /// nil when there is nothing to send (no results, the boss room's, another room's, or already sent).
    public mutating func trySend(roomIndex: Int? = nil) -> Int? {
        guard let room = openRoom, canContinue, roomIndex.map({ $0 == room }) ?? true else { return nil }
        sentRoom = room
        return room
    }
}

/// The room results table's stars and ranks, per column (damage, healing, saves). A star marks the top value
/// (ties share it; a column of zeros has none). A rank is 1 + the heroes above you ("#1 DAMAGE"; ties share
/// it); nothing done has no rank. Kotlin twin: `ResultsRanking` in android/net.
public enum ResultsRanking {
    public static func stars(_ values: [Int]) -> [Bool] {
        guard let top = values.max() else { return [] }
        return values.map { top > 0 && $0 == top }
    }

    public static func rank(_ values: [Int], _ index: Int) -> Int? {
        guard values.indices.contains(index), values[index] > 0 else { return nil }
        return 1 + values.filter { $0 > values[index] }.count
    }

    /// This phone's rank line, only the real ranks ("#1 DAMAGE · #2 HEALING"); nil when the hero did nothing in
    /// any column (the row already shows the zeros).
    public static func rankLine(damage: [Int], healing: [Int], saves: [Int], index: Int) -> String? {
        let parts = [(damage, "DAMAGE"), (healing, "HEALING"), (saves, "SAVES")]
            .compactMap { values, name in rank(values, index).map { "#\($0) \(name)" } }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// The "+N" on the power bar when a room starts after the results: what the bar's whole-point number gains,
/// from the power the host held during the results (`heldTenths`, as the last State said) plus
/// `raid.betweenRoomPower`, capped at `maxPower`. Kotlin twin: `PowerRefill` in android/net.
public enum PowerRefill {
    public static func amount(heldTenths: Int, maxPower: Int, betweenRoomPower: Int) -> Int {
        let after = min(maxPower * 10, heldTenths + betweenRoomPower * 10)
        return max(0, after / 10 - heldTenths / 10)
    }
}
