import Foundation

/// What a Raid host keeps per seat for the run record (event stats), from the phone's Hellos.
///
/// - The hero id is frozen once the run has started (as the class and portrait are), so every write of the run's
///   record keys the row the same way (a changed key would leave a ghost row in the synced `players` map).
/// - Bot mode is sticky for the run: a seat that played in bot mode at any point in the run is a bot row (saved, never
///   ranked, no code), even if bot mode was turned off before the end. `runStarted` latches the seat's mode at the start.
/// - The code hash is the latest one a Hello carried (a phone that left another run early may move to a fresh code);
///   a Hello without one (still hashing) never clears it. A bot row never has one.
public struct RunSeatState: Equatable, Sendable {
    public private(set) var heroID = ""
    public private(set) var codeHash = ""
    /// The latest Hello's bot mode.
    public private(set) var botNow = false
    /// Bot mode at any point since the run started.
    public private(set) var botThisRun = false

    public init() {}

    /// A Hello. `fallbackID`: the player id, for an older phone that sends no hero id.
    public mutating func hello(heroID: String, codeHash: String, botMode: Bool, fallbackID: String, runStarted: Bool) {
        if !runStarted || self.heroID.isEmpty { self.heroID = heroID.isEmpty ? fallbackID : heroID }
        botNow = botMode
        if runStarted && botMode { botThisRun = true }
        if !codeHash.isEmpty { self.codeHash = codeHash }
    }

    /// The run started: the seat's bot mode right now counts for the whole run.
    public mutating func runStarted() { botThisRun = botNow }

    /// Back in the lobby: the next run starts clean.
    public mutating func backToLobby() { botThisRun = false }

    /// The record's bot flag and hash for this seat.
    public var isBotRow: Bool { botThisRun || botNow }
    public var recordHash: String? { isBotRow || codeHash.isEmpty ? nil : codeHash }
}
