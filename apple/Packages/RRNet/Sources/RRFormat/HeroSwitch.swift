/// The `RR_HERO=Name` test switch (with `RR_CLASS`): which saved hero it selects, or that it makes a new one.
/// Kotlin twin: `HeroSwitch` (android/net, for `--es hero` / `--es classId`), same rule and test vectors.
///
/// The rule (docs/guide/02): a hero with that name, and with that class when a class is given, is selected. With no
/// match a new hero is made with that name and the class (warrior when none is given). An existing hero is never
/// edited: a hero of the same name but another class stays as it is, and the switch makes a second one of the class
/// asked for (so a test always gets the class it asked for).
///
/// Switches are never saved (AGENTS.md): selecting a saved hero is for this launch only, and the saved selection stays as
/// it was. A hero the switch creates is saved, with its selection, as before (`CharacterRoster.init`, tested in
/// RRNetViewTests `CharacterRosterSwitchTests`).
public enum HeroSwitch {
    public struct Hero: Equatable {
        public let id: String
        public let name: String
        public let classID: String
        public init(id: String, name: String, classID: String) { self.id = id; self.name = name; self.classID = classID }
    }

    public enum Choice: Equatable {
        /// Select this saved hero.
        case select(id: String)
        /// Make a new hero with this name and class (and select it).
        case create(name: String, classID: String)
    }

    /// The class a new hero gets when the switch names none.
    public static let defaultClass = "warrior"

    /// nil when the switch is off (no name).
    public static func choose(heroes: [Hero], name: String?, classID: String?) -> Choice? {
        guard let name, !name.isEmpty else { return nil }
        let wanted = classID.flatMap { $0.isEmpty ? nil : $0 }
        if let hit = heroes.first(where: { $0.name == name && (wanted == nil || $0.classID == wanted) }) { return .select(id: hit.id) }
        return .create(name: name, classID: wanted ?? defaultClass)
    }
}
