import Testing
import RRFormat

/// The host's secret entry (docs/superpowers/specs/2026-11-20-ditto-office-adam-design.md): in the presence viewer,
/// search `adam_fish` and tap the search icon; the viewer closes and the next run is Ditto Office. Lobby only: during
/// a run (or on its results screen) it does nothing. Phones never wire the search to it (their viewer has no handler).
struct SecretEntryTests {
    @Test func adamFishIsTheSecret() {
        #expect(SecretEntry.isDittoOffice("adam_fish"))
    }

    @Test func surroundingSpacesAndCaseDontMatter() {
        // A phone-style keyboard can add a trailing space or a capital; the word itself must still be exact.
        #expect(SecretEntry.isDittoOffice("  adam_fish "))
        #expect(SecretEntry.isDittoOffice("Adam_Fish"))
        #expect(SecretEntry.isDittoOffice("ADAM_FISH\n"))
    }

    @Test func anythingElseIsAnOrdinarySearch() {
        for q in ["", " ", "adam", "adam fish", "adamfish", "adam-fish", "adam_fishy", "#adam_fish", "adam__fish", "a dam_fish", "Adam Fish"] {
            #expect(!SecretEntry.isDittoOffice(q), "\(q)")
        }
    }

    @Test func inTheLobbyItOpensDittoOffice() {
        #expect(SecretEntry.outcome("adam_fish", inLobby: true) == .dittoOffice)
    }

    @Test func duringARunItDoesNothing() {
        #expect(SecretEntry.outcome("adam_fish", inLobby: false) == .ignored)
    }

    @Test func anOrdinarySearchStaysASearch() {
        #expect(SecretEntry.outcome("Mira", inLobby: true) == .search)
        #expect(SecretEntry.outcome("Mira", inLobby: false) == .search)
        #expect(SecretEntry.outcome("", inLobby: true) == .search)
    }
}
