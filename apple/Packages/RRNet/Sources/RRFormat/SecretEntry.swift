import Foundation

/// The host's secret entry to Ditto Office (docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md): in the
/// host's presence viewer (the mesh graph), search `adam_fish` and tap the search icon. The viewer closes and the next
/// run is Ditto Office. Lobby only; during a run (or on its results screen) it does nothing. Host only: the phones'
/// presence viewers have no handler for it, so there it is just a search with no hits.
public enum SecretEntry {
    /// The word to search for.
    public static let dittoOfficeWord = "adam_fish"

    public enum Outcome: Equatable, Sendable {
        /// Not the secret: an ordinary peer search.
        case search
        /// The secret, in the lobby: close the viewer, Ditto Office for the next run.
        case dittoOffice
        /// The secret while a run is in progress (or its results are up): nothing happens.
        case ignored
    }

    /// Exactly `adam_fish`, ignoring the spaces (and newlines) around it and the case.
    public static func isDittoOffice(_ query: String) -> Bool {
        query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == dittoOfficeWord
    }

    /// What the host's search icon does with `query`. `inLobby`: no run started and no results screen up.
    public static func outcome(_ query: String, inLobby: Bool) -> Outcome {
        guard isDittoOffice(query) else { return .search }
        return inLobby ? .dittoOffice : .ignored
    }
}
