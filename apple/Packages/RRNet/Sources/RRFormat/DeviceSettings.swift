import Foundation
import RRRules

// System Configuration (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 1):
// what the cog's screen saves on this device (UserDefaults), and the `RR_*` launch switches that win
// over it for one launch without being saved. Kotlin twin: `DeviceSettings.kt` in android/net.

/// The host's difficulty: the players' vote, or a fixed pick that overrides it from the next run on.
public enum DifficultyChoice: String, CaseIterable, Codable, Sendable {
    case vote, easy, normal, hard

    public var title: String { self == .vote ? "PLAYERS VOTE" : rawValue.uppercased() }
}

/// GRAPHICS: how much decorative motion the duel and the booth show (the effects module's full or reduced level; on iOS
/// the reduced level also draws the duel at 30 fps, except while a card is held). AUTO is full unless Low Power Mode or
/// heat call for less (`reduced(...)`); FULL and REDUCED force it, for demos and slow devices. Reduce Motion always
/// reduces, whatever the pick. Twin of Android's `EffectsChoice` (same names and words; there AUTO follows Game Mode).
public enum EffectsChoice: String, CaseIterable, Codable, Sendable {
    case auto, full, reduced

    public var title: String { rawValue.uppercased() }

    /// The launch switch `RR_EFFECTS=auto|full|reduced`; nil for anything else.
    public static func fromArg(_ arg: String?) -> EffectsChoice? {
        arg.flatMap { EffectsChoice(rawValue: $0.trimmingCharacters(in: .whitespaces).lowercased()) }
    }

    /// The pick's hint on the GRAPHICS screen. Kotlin twin: `EffectsChoice.hint` (same words, pinned by both platforms'
    /// tests). Not in `cpp/`: Android's settings page is built in Kotlin, which can't reach the C++ module's words.
    public var hint: String {
        switch self {
        case .auto: "fits the device"
        case .full: "every effect"
        case .reduced: "fewer effects"
        }
    }

    /// The line under the picks on both platforms (Kotlin twin `EffectsChoice.FOOTER`).
    public static let footer = "Reduced effects keep every number and warning visible."

    /// Why AUTO is reduced right now, in the order checked; nil = full. Pure.
    public static func autoReason(lowPower: Bool, hot: Bool) -> String? {
        if lowPower { return "Low Power Mode" }
        if hot { return "the device is hot" }
        return nil
    }

    /// The GRAPHICS screen's "NOW · …" line: what is in force and why. Pure.
    public static func statusLine(_ choice: EffectsChoice, reduceMotion: Bool, lowPower: Bool, hot: Bool) -> String {
        if reduceMotion { return "NOW · Reduced effects (Reduce Motion is on)" }
        switch choice {
        case .full: return "NOW · Full effects"
        case .reduced: return "NOW · Reduced effects"
        case .auto:
            if let why = autoReason(lowPower: lowPower, hot: hot) { return "NOW · Reduced effects (\(why))" }
            return "NOW · Full effects"
        }
    }

    /// Whether the effects run at the reduced level: Reduce Motion always reduces; otherwise the choice, and for AUTO Low
    /// Power Mode or a serious or critical thermal state. Pure.
    public static func reduced(_ choice: EffectsChoice, reduceMotion: Bool, lowPower: Bool, hot: Bool) -> Bool {
        if reduceMotion { return true }
        switch choice {
        case .full: return false
        case .reduced: return true
        case .auto: return autoReason(lowPower: lowPower, hot: hot) != nil
        }
    }
}

/// AUTO's heat trigger with hysteresis: it turns on at a serious or critical thermal state (`ProcessInfo.ThermalState`
/// raw values 2 and 3) and off only back at nominal (0), so a phone hovering at the edge doesn't flip the level, and
/// wipe the effects in flight, again and again. Pure.
public struct HotLatch: Equatable, Sendable {
    public private(set) var hot = false
    public init() {}

    /// The latch after a thermal state (0 nominal, 1 fair, 2 serious, 3 critical).
    public mutating func update(thermalState: Int) -> Bool {
        if thermalState >= 2 { hot = true } else if thermalState == 0 { hot = false }
        return hot
    }
}

/// Event mode: off by default. A label only (discovery stays on `_id.eventId = "dev"`).
public struct EventSettings: Codable, Equatable, Sendable {
    public var enabled: Bool
    public var name: String
    /// Host only: which table this is ("Table 4").
    public var tableLabel: String

    public static let maxLength = 24

    public init(enabled: Bool = false, name: String = "", tableLabel: String = "") {
        self.enabled = enabled; self.name = name; self.tableLabel = tableLabel
    }

    /// The event name others see: trimmed, nil when event mode is off or the name is blank.
    public var eventName: String? { enabled ? Self.clean(name) : nil }
    /// The table label others see: trimmed, nil when event mode is off or the label is blank.
    public var table: String? { enabled ? Self.clean(tableLabel) : nil }

    /// Trimmed and at most `maxLength` characters; nil when blank.
    public static func clean(_ raw: String) -> String? {
        let s = String(raw.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxLength))
        return s.isEmpty ? nil : s
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        tableLabel = try c.decodeIfPresent(String.self, forKey: .tableLabel) ?? ""
    }
}

/// "Table 4 · DevCon": what a phone shows for the table it's at (either part may be missing).
public enum TableEventLabel {
    public static func text(table: String?, event: String?) -> String? {
        let parts = [table, event].compactMap { $0.flatMap(EventSettings.clean) }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}

/// The host's saved System Configuration.
public struct HostSettings: Codable, Equatable, Sendable {
    public var difficulty: DifficultyChoice
    public var event: EventSettings
    /// GRAPHICS (the booth's live match).
    public var effects: EffectsChoice
    /// SOUND (Master, Music, Effects, ON/OFF).
    public var sound: SoundSettings

    public static let key = "hostSettings"

    public init(difficulty: DifficultyChoice = .vote, event: EventSettings = EventSettings(), effects: EffectsChoice = .auto,
                sound: SoundSettings = SoundSettings()) {
        self.difficulty = difficulty; self.event = event; self.effects = effects; self.sound = sound
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        difficulty = (try? c.decodeIfPresent(DifficultyChoice.self, forKey: .difficulty)) ?? .vote
        event = (try? c.decodeIfPresent(EventSettings.self, forKey: .event)) ?? EventSettings()
        effects = (try? c.decodeIfPresent(EffectsChoice.self, forKey: .effects)) ?? .auto
        sound = ((try? c.decodeIfPresent(SoundSettings.self, forKey: .sound)) ?? nil) ?? SoundSettings()
    }

    /// `RR_DIFFICULTY=easy|normal|hard|vote`, `RR_EVENT=Name`, `RR_TABLE_LABEL=Table 4`, `RR_EFFECTS=auto|full|reduced`,
    /// `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` (test runs).
    public static func applyLaunchSwitches(_ s: inout HostSettings, environment: [String: String]) {
        if let d = environment["RR_DIFFICULTY"].flatMap({ DifficultyChoice(rawValue: $0.lowercased()) }) { s.difficulty = d }
        if let name = environment["RR_EVENT"] { s.event.enabled = true; s.event.name = name }
        if let label = environment["RR_TABLE_LABEL"] { s.event.enabled = true; s.event.tableLabel = label }
        if let e = EffectsChoice.fromArg(environment["RR_EFFECTS"]) { s.effects = e }
        s.sound = s.sound.withSwitches(environment: environment)
    }
}

/// Settings with a SOUND section (`HostSettings`, `PhoneSettings`).
public protocol SoundSettingsHolder {
    var sound: SoundSettings { get set }
}

extension HostSettings: SoundSettingsHolder {}
extension PhoneSettings: SoundSettingsHolder {}

/// A phone's saved System Configuration (bot mode is saved on its own, as `BotSettings`).
public struct PhoneSettings: Codable, Equatable, Sendable {
    public var event: EventSettings
    /// GRAPHICS (the duel).
    public var effects: EffectsChoice
    /// SOUND (Master, Music, Effects, ON/OFF).
    public var sound: SoundSettings

    public static let key = "phoneSettings"

    public init(event: EventSettings = EventSettings(), effects: EffectsChoice = .auto, sound: SoundSettings = SoundSettings()) {
        self.event = event; self.effects = effects; self.sound = sound
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        event = (try? c.decodeIfPresent(EventSettings.self, forKey: .event)) ?? EventSettings()
        effects = (try? c.decodeIfPresent(EffectsChoice.self, forKey: .effects)) ?? .auto
        sound = ((try? c.decodeIfPresent(SoundSettings.self, forKey: .sound)) ?? nil) ?? SoundSettings()
    }

    /// `RR_EVENT=Name`, `RR_EFFECTS=auto|full|reduced`, `RR_SOUND=off|on`, `RR_MUSIC=<0-100>`, `RR_SFX=<0-100>` (test runs).
    public static func applyLaunchSwitches(_ s: inout PhoneSettings, environment: [String: String]) {
        if let name = environment["RR_EVENT"] { s.event.enabled = true; s.event.name = name }
        if let e = EffectsChoice.fromArg(environment["RR_EFFECTS"]) { s.effects = e }
        s.sound = s.sound.withSwitches(environment: environment)
    }
}

/// Saved settings plus this launch's switches. `effective` is what the app uses; `saved` is what's on
/// disk. A launch switch changes only `effective`; a change made on the screen goes to both (so it
/// shows at once and survives relaunch), leaving the other switched fields as they were.
public struct SettingsStore<Value: Codable & Equatable> {
    private let defaults: UserDefaults
    private let key: String
    public private(set) var saved: Value
    public private(set) var effective: Value

    public init(defaults: UserDefaults = .standard, key: String, fallback: Value, launchSwitches: (inout Value) -> Void = { _ in }) {
        self.defaults = defaults
        self.key = key
        let loaded = defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(Value.self, from: $0) } ?? fallback
        saved = loaded
        var e = loaded
        launchSwitches(&e)
        effective = e
    }

    /// A change from the screen: applied now and saved.
    public mutating func update(_ change: (inout Value) -> Void) {
        change(&effective)
        change(&saved)
        if let data = try? JSONEncoder().encode(saved) { defaults.set(data, forKey: key) }
    }
}

public extension SettingsStore where Value: SoundSettingsHolder {
    /// A SOUND press from the screen, per field (ruling R15, as MonoGame `ChangeSound` and Kotlin
    /// `PhoneSettingsStore.setSound`): the touched field goes to both `effective` and `saved`; every other field keeps
    /// its saved value on disk and its switched value this launch, so a launch switch (`RR_SOUND`, `RR_MUSIC`,
    /// `RR_SFX`) on a field nobody touched is never saved. Nothing is written when both already match.
    mutating func setSound(_ change: SoundChange) {
        guard change.applied(to: saved.sound) != saved.sound || change.applied(to: effective.sound) != effective.sound
        else { return }
        update { $0.sound = change.applied(to: $0.sound) }
    }
}

/// One of this phone's own claim codes, kept on the phone only (never synced): the code (display form), which record
/// it belongs to, and the player's own row as the phone saw it, so a player who left early can still show it.
/// `kind`: "run" / "arena". `recordId`: the run id (PhaseChange.run_id; empty from an older host) or the Arena match id.
/// `hostCode`: the Raid host's device code (empty for the Arena). Result fields stay nil until the phone sees the end.
/// Twin of the Kotlin `LocalClaim` (android/core) (same JSON keys).
public struct LocalClaim: Codable, Equatable, Sendable {
    public var code: String
    public var kind: String
    public var recordId: String = ""
    public var hostCode: String = ""
    public var heroId: String = ""
    public var characterName: String = ""
    public var classId: String = ""
    public var portraitId: Int = 0
    public var eventName: String?
    public var tableLabel: String?
    public var atMs: Int64 = 0
    /// Run: "won" / "lost" / "ended"; Arena: "win" / "lose" / "draw".
    public var outcome: String?
    public var score: Int?
    public var damage: Int?
    public var healing: Int?
    public var saves: Int?
    public var hpLeft: Int?
    public var opponentName: String?

    public init(code: String, kind: String, recordId: String = "", hostCode: String = "", heroId: String = "",
                characterName: String = "", classId: String = "", portraitId: Int = 0, eventName: String? = nil,
                tableLabel: String? = nil, atMs: Int64 = 0, outcome: String? = nil, score: Int? = nil, damage: Int? = nil,
                healing: Int? = nil, saves: Int? = nil, hpLeft: Int? = nil, opponentName: String? = nil) {
        self.code = code; self.kind = kind; self.recordId = recordId; self.hostCode = hostCode; self.heroId = heroId
        self.characterName = characterName; self.classId = classId; self.portraitId = portraitId; self.eventName = eventName
        self.tableLabel = tableLabel; self.atMs = atMs; self.outcome = outcome; self.score = score; self.damage = damage
        self.healing = healing; self.saves = saves; self.hpLeft = hpLeft; self.opponentName = opponentName
    }
}

/// This device's own claim codes from past runs and Arena matches, with the player's own row (`LocalClaim`, JSON under
/// `key`), and the code waiting for the next run (`nextKey`). Never synced: only the codes' hashes leave the phone.
/// CLEAR PLAYERS FROM DEVICE removes them with the heroes. Twin of the Kotlin `ClaimCodeHistory` (android/net).
public enum ClaimCodeHistory {
    public static let key = "claimCodes"
    public static let nextKey = "claimCodeNext"
    /// The most codes a phone keeps (the oldest go first).
    public static let max = 100

    /// Every saved entry, oldest first.
    public static func entries(_ defaults: UserDefaults = .standard) -> [LocalClaim] {
        guard let data = defaults.data(forKey: key) else { return [] }
        return (try? JSONDecoder().decode([LocalClaim].self, from: data)) ?? []
    }

    /// The codes, oldest first (an early build saved a plain string list).
    public static func codes(_ defaults: UserDefaults = .standard) -> [String] {
        if let plain = defaults.stringArray(forKey: key) { return plain }
        return entries(defaults).map(\.code)
    }

    private struct Request: Encodable {
        var action: String
        var list: [LocalClaim]
        var heroId: String?
        var entry: LocalClaim?
    }

    private static func apply(_ action: String, list: [LocalClaim], heroId: String? = nil, entry: LocalClaim? = nil) -> [LocalClaim] {
        struct Reply: Decodable { let value: [LocalClaim] }
        let request = Request(action: action, list: list, heroId: heroId, entry: entry)
        // LocalClaim contains only JSON scalars. The ABI preserves these fields verbatim.
        do {
            let data = try JSONEncoder().encode(request)
            let reply = data.withUnsafeBytes { buffer in
                rr_records_query(buffer.bindMemory(to: CChar.self).baseAddress, Int32(clamping: data.count))
            }
            guard let reply else { preconditionFailure("Could not allocate the claim history response") }
            defer { rr_records_free(reply) }
            return try JSONDecoder().decode(Reply.self, from: Data(bytes: reply, count: strlen(reply))).value
        } catch { preconditionFailure("Invalid local claim history response: \(error)") }
    }

    public static func save(_ list: [LocalClaim], _ defaults: UserDefaults = .standard) {
        if let data = try? JSONEncoder().encode(apply("localSave", list: list)) { defaults.set(data, forKey: key) }
    }

    /// The codes MY CODES shows: only those of the selected hero (`heroId`, `HeroCharacter.id`), in `list`'s order. No hero
    /// selected (nil or blank) shows none, so a shared booth phone never hands the previous player's codes to the next
    /// one. CLEAR PLAYERS still removes them all. Twin of the Kotlin `LocalClaims.forHero` (android/core).
    public static func forHero(_ list: [LocalClaim], _ heroId: String?) -> [LocalClaim] {
        apply("localForHero", list: list, heroId: heroId)
    }

    /// `list` with `entry` added, or replacing the entry with the same code.
    public static func upsert(_ list: [LocalClaim], _ entry: LocalClaim) -> [LocalClaim] {
        apply("localUpsert", list: list, entry: entry)
    }

    public static func clear(_ defaults: UserDefaults = .standard) {
        defaults.removeObject(forKey: key)
        defaults.removeObject(forKey: nextKey)
        defaults.removeObject(forKey: ClaimBook.nextRunKey)
    }
}

/// This phone's claim codes (spec project 2, "Claim codes are secret"): the phone makes each code and keeps it; only
/// its hash goes out (Raid: in Hello; Arena: in the phone's own `arenaResults` record).
///
/// Raid: a fresh code for every run, never reused. `nextCode` is the code for the run this phone joins next (made and
/// saved on first use, so a phone restarted mid-run keeps the hash its host has). When a run starts, `startRun`
/// commits the code to that run id (`nextRunKey`), and saves it with the player's row unless the phone is a bot.
/// After that the code belongs to that run only: `finishRun` (the results of that run) adds the result and moves on
/// to a fresh code, `leftRun` (the phone left mid-run) moves on too, and a code committed to another run is never
/// used for a new one (`startRun` makes a fresh one; the caller says Hello again). Arena: `addArena` makes a fresh
/// code per match. Twin of the Kotlin `ClaimBook` (android/net).
public struct ClaimBook {
    private let defaults: UserDefaults
    private let generate: () -> String

    /// The run the current `nextCode` is committed to ("?" = a run with no id, from an older host).
    public static let nextRunKey = "claimCodeNextRun"

    public init(defaults: UserDefaults = .standard, generate: @escaping () -> String = { Stats.ClaimCode.generate() }) {
        self.defaults = defaults
        self.generate = generate
    }

    /// The code for the next (or current) run; made and saved if there is none.
    public var nextCode: String {
        if let saved = defaults.string(forKey: ClaimCodeHistory.nextKey), Stats.ClaimCode.isValid(saved) { return saved }
        let code = generate()
        defaults.set(code, forKey: ClaimCodeHistory.nextKey)
        defaults.removeObject(forKey: Self.nextRunKey)
        return code
    }

    public var entries: [LocalClaim] { ClaimCodeHistory.entries(defaults) }

    private static func tag(_ runId: String) -> String { runId.isEmpty ? "?" : runId }
    private var committedRun: String { defaults.string(forKey: Self.nextRunKey) ?? "" }

    private func rotate() {
        defaults.set(generate(), forKey: ClaimCodeHistory.nextKey)
        defaults.removeObject(forKey: Self.nextRunKey)
    }

    /// The run started (the first PhaseChange with its run id): the current code is committed to it and, unless the
    /// phone is a bot (`keep` false: bots get no code), saved with the player's row. A code committed to another run
    /// (the phone left it early, or played it as a bot) is never reused: the new run gets a fresh code, and the caller
    /// says Hello again so the host has its hash (compare `nextCode` before and after).
    @discardableResult
    public func startRun(runId: String, keep: Bool = true, hostCode: String, heroId: String, characterName: String, classId: String,
                         portraitId: Int, eventName: String?, tableLabel: String?, atMs: Int64) -> LocalClaim? {
        _ = nextCode
        let committed = committedRun
        if !committed.isEmpty, committed != Self.tag(runId) { rotate() }
        let code = nextCode
        defaults.set(Self.tag(runId), forKey: Self.nextRunKey)
        guard keep else { return nil }
        let list = entries
        if let old = list.first(where: { $0.code == code }) { return old }
        let entry = LocalClaim(code: code, kind: Stats.RecordKind.run.rawValue, recordId: runId, hostCode: hostCode, heroId: heroId,
                               characterName: characterName, classId: classId, portraitId: portraitId, eventName: eventName,
                               tableLabel: tableLabel, atMs: atMs)
        ClaimCodeHistory.save(ClaimCodeHistory.upsert(list, entry), defaults)
        return entry
    }

    /// Run `runId`'s results: the entry for its code gets them, and the next run gets a fresh code. Nothing happens for
    /// a run the code isn't committed to (this phone never saw it start, or it's another run's results). Returns the
    /// finished entry (nil for a bot run, which has none).
    @discardableResult
    public func finishRun(runId: String, outcome: String, score: Int, damage: Int?, healing: Int?, saves: Int?) -> LocalClaim? {
        guard committedRun == Self.tag(runId) else { return nil }
        let code = nextCode
        let list = entries
        var done = list.first(where: { $0.code == code && $0.kind == Stats.RecordKind.run.rawValue })
        if var d = done {
            d.outcome = outcome
            d.score = score
            d.damage = damage ?? d.damage
            d.healing = healing ?? d.healing
            d.saves = saves ?? d.saves
            ClaimCodeHistory.save(ClaimCodeHistory.upsert(list, d), defaults)
            done = d
        }
        rotate()
        return done
    }

    /// The phone left a run before its results: its code stays with that run (and its entry), and the next run gets a
    /// fresh one. Nothing happens outside a run.
    public func leftRun() {
        if !committedRun.isEmpty { rotate() }
    }

    /// An Arena match ended: a fresh code for it, saved with the player's side.
    @discardableResult
    public func addArena(matchId: String, heroId: String, characterName: String, classId: String, portraitId: Int, eventName: String?,
                         outcome: String, hpLeft: Int, damage: Int, opponentName: String, atMs: Int64) -> LocalClaim {
        let entry = LocalClaim(code: generate(), kind: Stats.RecordKind.arena.rawValue, recordId: matchId, heroId: heroId,
                               characterName: characterName, classId: classId, portraitId: portraitId, eventName: eventName,
                               atMs: atMs, outcome: outcome, damage: damage, hpLeft: hpLeft, opponentName: opponentName)
        ClaimCodeHistory.save(ClaimCodeHistory.upsert(entries, entry), defaults)
        return entry
    }
}

/// CLEAR PLAYERS FROM DEVICE (phones), the saved part: every hero, the selected hero, bot mode, the past
/// claim codes and the remembered join code go, and the phone gets a fresh player id (hosts key seats by it,
/// so the next person can't reclaim the last person's seat mid-raid); network, event and the device code stay. The app also leaves
/// any table or Arena match and forgets the heroes in memory (`CharacterRoster.removeAll`).
public enum PlayerReset {
    /// The UserDefaults keys that hold this device's players.
    public static let playerKeys = ["characters", "selectedCharacter", "botMode", "lastJoinCode"]
    /// This install's player id (Hello / ArenaHello `player_id`), 16 random bytes.
    public static let playerIDKey = "playerID"

    public static func clearSaved(_ defaults: UserDefaults = .standard) {
        playerKeys.forEach { defaults.removeObject(forKey: $0) }
        ClaimCodeHistory.clear(defaults)
        defaults.set(newPlayerID(), forKey: playerIDKey)
    }

    /// A new random player id.
    public static func newPlayerID() -> Data { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }
}
