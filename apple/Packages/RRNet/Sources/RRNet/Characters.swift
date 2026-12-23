import Foundation
import Observation
import RRFormat

/// What a player puts in Ditto presence peer metadata: small, non-sensitive, ~50 bytes
/// (the docs and skills both say keep it small; it travels in every connection handshake).
public struct PlayerMetadata: Sendable, Equatable {
    public let name: String
    public let classID: String
    public let portraitID: Int
    /// Where the player is (`PresencePlace`): the mesh graph shows the hero's portrait only
    /// once they're in a lobby or a game, and the device code before that.
    public var place: PresencePlace = .menu

    var dictionary: [String: Any?] {
        ["name": name, "class": classID, "portrait": portraitID, "code": DeviceCode.current, "at": place.rawValue]
    }

    /// The hero name from a peer's metadata, if it set one.
    static func name(_ metadata: [String: Any?]) -> String? {
        guard let name = (metadata["name"] ?? nil) as? String, !name.isEmpty else { return nil }
        return name
    }
}

/// Where a player is, sent as `at` in presence metadata (same strings on Android).
public enum PresencePlace: String, Sendable {
    case menu, lobby, raid, arena
}

/// A short random code that tells devices apart in the mesh graph before anyone has picked a
/// hero (shown on the intro screen and sent as `code` in presence metadata). Made once per
/// install. No 0/O/1/I/L, so it reads cleanly in the pixel font.
public enum DeviceCode {
    private static let alphabet = Array("ABCDEFGHJKMNPQRSTUVWXYZ23456789")

    public static let current: String = {
        let defaults = UserDefaults.standard
        if let saved = defaults.string(forKey: "deviceCode"), saved.count == 4 { return saved }
        let code = String((0..<4).map { _ in alphabet.randomElement()! })
        defaults.set(code, forKey: "deviceCode")
        return code
    }()
}

/// One of the player's saved heroes.
public struct HeroCharacter: Codable, Identifiable, Sendable, Equatable {
    public let id: String
    public var name: String
    public var classID: String
    public var portraitID: Int

    public init(id: String = UUID().uuidString, name: String, classID: String, portraitID: Int) {
        self.id = id; self.name = name; self.classID = classID; self.portraitID = portraitID
    }
}

/// The player's heroes, kept on this device (UserDefaults). One is selected; that hero's name,
/// class and portrait are what the table and the mesh see.
@MainActor
@Observable
public final class CharacterRoster {
    public private(set) var characters: [HeroCharacter] = []
    public private(set) var selectedID: String?
    /// Called whenever the selected hero changes or is edited (wired by the app).
    public var onSelect: ((HeroCharacter) -> Void)?

    /// Name rules from the shared C++ `PlayerNames` (set by the app): clean while typing,
    /// and a problem message (nil = OK).
    public var cleanName: (String) -> String = { String($0.prefix(12)) }
    public var nameProblem: (String) -> String? = { $0.trimmingCharacters(in: .whitespaces).isEmpty ? "Give your hero a name" : nil }

    private let defaults: UserDefaults

    public convenience init() { self.init(defaults: .standard) }

    init(defaults: UserDefaults) {
        self.defaults = defaults
        if let data = defaults.data(forKey: "characters"),
           let saved = try? JSONDecoder().decode([HeroCharacter].self, from: data) {
            characters = saved
        }
        selectedID = defaults.string(forKey: "selectedCharacter").flatMap { id in characters.contains { $0.id == id } ? id : nil }
            ?? characters.first?.id
        // Test runs: RR_HERO=Name selects the hero with that name (and RR_CLASS's class, when given), or creates it
        // (`HeroSwitch`, the rule and its tests).
        let env = ProcessInfo.processInfo.environment
        switch HeroSwitch.choose(heroes: characters.map { HeroSwitch.Hero(id: $0.id, name: $0.name, classID: $0.classID) },
                                 name: env["RR_HERO"], classID: env["RR_CLASS"]) {
        case .select(let id):
            selectedID = id // this launch only: switches are never saved, the saved selection stays as it was
        case .create(let name, let classID):
            let hero = HeroCharacter(name: name, classID: classID, portraitID: Portraits.ids.randomElement() ?? 1)
            characters.append(hero)
            selectedID = hero.id
            persist()
        case nil:
            break
        }
    }

    public var selected: HeroCharacter? { characters.first { $0.id == selectedID } }

    public func select(_ id: String) {
        guard let hero = characters.first(where: { $0.id == id }) else { return }
        selectedID = id
        persist()
        onSelect?(hero)
    }

    /// Adds a new hero or updates an existing one (same id), and selects it.
    public func save(_ hero: HeroCharacter) {
        if let i = characters.firstIndex(where: { $0.id == hero.id }) { characters[i] = hero } else { characters.append(hero) }
        select(hero.id)
    }

    public func delete(_ id: String) {
        characters.removeAll { $0.id == id }
        if selectedID == id { selectedID = characters.first?.id }
        persist()
        if let hero = selected { onSelect?(hero) }
    }

    /// CLEAR PLAYERS FROM DEVICE: every hero and the selection go (memory and UserDefaults, with bot
    /// mode and the past claim codes: `PlayerReset`). `onClear` lets the app drop the hero from presence.
    public func removeAll() {
        characters = []
        selectedID = nil
        PlayerReset.clearSaved(defaults)
        onClear?()
    }

    /// Called after `removeAll` (wired by the app: presence metadata goes back to the device code only).
    public var onClear: (() -> Void)?

    /// Re-announce the selected hero (at launch, once Ditto is up).
    public func announce() {
        if let hero = selected { onSelect?(hero) }
        // Test runs: RR_RENAME_AFTER=20:Beta renames the selected hero after 20 s (checks whether a
        // presence metadata change reaches peers that are already connected).
        if let spec = ProcessInfo.processInfo.environment["RR_RENAME_AFTER"], let colon = spec.firstIndex(of: ":"),
           let seconds = UInt64(spec[..<colon]), var hero = selected {
            let newName = String(spec[spec.index(after: colon)...])
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: seconds * 1_000_000_000)
                hero.name = newName
                AppLog.log("test: renaming the hero to \(newName)")
                self?.save(hero)
            }
        }
    }

    private func persist() {
        if let data = try? JSONEncoder().encode(characters) { defaults.set(data, forKey: "characters") }
        defaults.set(selectedID, forKey: "selectedCharacter")
    }
}
