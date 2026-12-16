import Foundation
import Testing
import RRFormat

/// System Configuration: settings survive relaunch, launch switches win for one launch without being saved,
/// and CLEAR PLAYERS FROM DEVICE removes only the players. Kotlin twin: `DeviceSettingsTest` in android/net.
struct DeviceSettingsTests {
    private func freshDefaults() -> UserDefaults {
        let name = "rr-tests-\(UUID().uuidString)"
        let d = UserDefaults(suiteName: name)!
        d.removePersistentDomain(forName: name)
        return d
    }

    @Test func settingsSurviveRelaunch() {
        let d = freshDefaults()
        var store = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        #expect(store.effective == HostSettings(), "off by default: players vote, no event")
        store.update { $0.difficulty = .hard; $0.event = EventSettings(enabled: true, name: "DevCon", tableLabel: "Table 4") }
        let relaunched = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        #expect(relaunched.effective.difficulty == .hard)
        #expect(relaunched.effective.event.eventName == "DevCon")
        #expect(relaunched.effective.event.table == "Table 4")
    }

    @Test func launchSwitchesWinWithoutBeingSaved() {
        let d = freshDefaults()
        var first = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        first.update { $0.difficulty = .easy }
        let env = ["RR_DIFFICULTY": "HARD", "RR_EVENT": "Expo"]
        var switched = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings()) {
            HostSettings.applyLaunchSwitches(&$0, environment: env)
        }
        #expect(switched.effective.difficulty == .hard, "the switch wins for this launch")
        #expect(switched.effective.event.eventName == "Expo")
        #expect(switched.saved.difficulty == .easy, "and isn't saved")
        // A change on the screen is saved; the other switched field stays switched for this launch.
        switched.update { $0.event.tableLabel = "Table 2" }
        #expect(switched.effective.difficulty == .hard)
        let plain = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        #expect(plain.effective.difficulty == .easy, "next launch without the switch: the saved pick")
        #expect(plain.effective.event.enabled == false, "RR_EVENT wasn't saved")
        #expect(plain.effective.event.tableLabel == "Table 2")
    }

    @Test func phoneEventSwitch() {
        let d = freshDefaults()
        let store = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings()) {
            PhoneSettings.applyLaunchSwitches(&$0, environment: ["RR_EVENT": "  DevCon  "])
        }
        #expect(store.effective.event.eventName == "DevCon")
        #expect(store.saved.event.eventName == nil)
    }

    @Test func graphicsChoiceSavesAndSwitches() throws {
        let d = freshDefaults()
        // Settings saved before GRAPHICS existed read as AUTO.
        d.set(Data(#"{"event":{"enabled":true,"name":"Expo"}}"#.utf8), forKey: PhoneSettings.key)
        var phone = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings())
        #expect(phone.effective.effects == .auto)
        phone.update { $0.effects = .reduced }
        #expect(SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings()).effective.effects == .reduced)
        // RR_EFFECTS wins for one launch and isn't saved; a bad value is ignored.
        let switched = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings()) {
            PhoneSettings.applyLaunchSwitches(&$0, environment: ["RR_EFFECTS": " FULL "])
        }
        #expect(switched.effective.effects == .full && switched.saved.effects == .reduced)
        var host = HostSettings()
        HostSettings.applyLaunchSwitches(&host, environment: ["RR_EFFECTS": "fancy"])
        #expect(host.effects == .auto)
        HostSettings.applyLaunchSwitches(&host, environment: ["RR_EFFECTS": "reduced"])
        #expect(host.effects == .reduced)
    }

    @Test func graphicsLevelRule() {
        // Reduce Motion always reduces.
        for c in EffectsChoice.allCases { #expect(EffectsChoice.reduced(c, reduceMotion: true, lowPower: false, hot: false)) }
        // FULL and REDUCED force it, whatever the device says.
        #expect(!EffectsChoice.reduced(.full, reduceMotion: false, lowPower: true, hot: true))
        #expect(EffectsChoice.reduced(.reduced, reduceMotion: false, lowPower: false, hot: false))
        // AUTO: full unless Low Power Mode or heat.
        #expect(!EffectsChoice.reduced(.auto, reduceMotion: false, lowPower: false, hot: false))
        #expect(EffectsChoice.reduced(.auto, reduceMotion: false, lowPower: true, hot: false))
        #expect(EffectsChoice.reduced(.auto, reduceMotion: false, lowPower: false, hot: true))
        #expect(EffectsChoice.autoReason(lowPower: true, hot: true) == "Low Power Mode")
        #expect(EffectsChoice.allCases.map(\.title) == ["AUTO", "FULL", "REDUCED"], "the same words as Android's picks")
    }

    /// The same words as Kotlin's `EffectsChoice.hint` / `FOOTER` (android/core `graphicsWordsMatchApple`).
    @Test func graphicsWordsMatchAndroid() {
        #expect(EffectsChoice.allCases.map(\.hint) == ["fits the device", "every effect", "fewer effects"])
        #expect(EffectsChoice.footer == "Reduced effects keep every number and warning visible.")
    }

    @Test func graphicsStatusLine() {
        #expect(EffectsChoice.statusLine(.auto, reduceMotion: false, lowPower: false, hot: false) == "NOW · Full effects")
        #expect(EffectsChoice.statusLine(.auto, reduceMotion: false, lowPower: true, hot: false) == "NOW · Reduced effects (Low Power Mode)")
        #expect(EffectsChoice.statusLine(.auto, reduceMotion: false, lowPower: false, hot: true) == "NOW · Reduced effects (the device is hot)")
        #expect(EffectsChoice.statusLine(.full, reduceMotion: false, lowPower: true, hot: true) == "NOW · Full effects")
        #expect(EffectsChoice.statusLine(.reduced, reduceMotion: false, lowPower: false, hot: false) == "NOW · Reduced effects")
        #expect(EffectsChoice.statusLine(.full, reduceMotion: true, lowPower: false, hot: false) == "NOW · Reduced effects (Reduce Motion is on)")
    }

    @Test func heatHasHysteresis() {
        var latch = HotLatch()
        // nominal 0, fair 1, serious 2, critical 3: on at serious, off only back at nominal.
        let seen = [1, 2, 1, 3, 0, 1].map { latch.update(thermalState: $0) }
        #expect(seen == [false, true, true, true, false, false])
    }

    @Test func eventLabelsAreTrimmedAndOnlyShownWhenOn() {
        var e = EventSettings(enabled: false, name: "DevCon", tableLabel: "Table 4")
        #expect(e.eventName == nil && e.table == nil)
        e.enabled = true
        e.name = "   "
        #expect(e.eventName == nil)
        #expect(e.table == "Table 4")
        e.name = String(repeating: "x", count: 40)
        #expect(e.eventName?.count == EventSettings.maxLength)
        #expect(TableEventLabel.text(table: "Table 4", event: "DevCon") == "Table 4 · DevCon")
        #expect(TableEventLabel.text(table: nil, event: "DevCon") == "DevCon")
        #expect(TableEventLabel.text(table: " ", event: nil) == nil)
    }

    @Test func clearPlayersKeepsNetworkAndEventSettings() {
        let d = freshDefaults()
        d.set(Data("[]".utf8), forKey: "characters")
        d.set("hero-1", forKey: "selectedCharacter")
        d.set(Data("{}".utf8), forKey: "botMode")
        d.set(["RR-7KQ4-2M"], forKey: ClaimCodeHistory.key)
        d.set(Data("{}".utf8), forKey: "transports")
        d.set("ABCD", forKey: "deviceCode")
        d.set(Data([1, 2, 3]), forKey: "playerID")
        d.set("LABX", forKey: "lastJoinCode")
        var phone = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings())
        phone.update { $0.event = EventSettings(enabled: true, name: "DevCon") }

        PlayerReset.clearSaved(d)

        for key in PlayerReset.playerKeys { #expect(d.object(forKey: key) == nil, "\(key) is gone") }
        #expect(ClaimCodeHistory.codes(d).isEmpty)
        #expect(d.data(forKey: "transports") != nil, "network settings stay")
        #expect(d.string(forKey: "deviceCode") == "ABCD")
        // A fresh player id, so the next person can't sit back down in the last person's seat (the host keys seats by it).
        let newID = d.data(forKey: PlayerReset.playerIDKey)
        #expect(newID != nil && newID != Data([1, 2, 3]))
        #expect(newID?.count == 16)
        #expect(d.string(forKey: "lastJoinCode") == nil, "no remembered table to rejoin")
        let reloaded = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings())
        #expect(reloaded.effective.event.eventName == "DevCon", "event settings stay")
    }

    @Test func oldOrDamagedSettingsFallBack() {
        let d = freshDefaults()
        d.set(Data("{\"difficulty\":\"nightmare\"}".utf8), forKey: HostSettings.key)
        let store = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        #expect(store.effective.difficulty == .vote)
        #expect(DifficultyChoice.vote.title == "PLAYERS VOTE")
    }

    // ── SOUND (game sound plan 3, Task 3). Kotlin twin: the same vectors in DeviceSettingsTest. ──

    @Test func soundDefaultsAreOn80_60_80() {
        let s = SoundSettings()
        #expect(s.on && s.master == 80 && s.music == 60 && s.effects == 80)
        #expect(HostSettings().sound == s && PhoneSettings().sound == s)
    }

    @Test func stepsAreTensClamped() {
        var s = SoundSettings()
        s = s.stepped(.master, by: 10)
        #expect(s.master == 90)
        s = s.stepped(.master, by: 10)
        #expect(s.master == 100)
        s = s.stepped(.master, by: 10)
        #expect(s.master == 100)
        let quiet = SoundSettings(music: 0).stepped(.music, by: -10)
        #expect(quiet.music == 0)
        #expect(SoundSettings().stepped(.effects, by: -10).effects == 70)
    }

    @Test func switchesWinWithoutBeingSaved() {
        let d = freshDefaults()
        var lines: [String] = []
        let switched = SoundSettings().withSwitches(sound: "OFF", music: "0", sfx: "30") { lines.append($0) }
        #expect(!switched.on && switched.music == 0 && switched.effects == 30 && switched.master == 80)
        #expect(lines.isEmpty)
        let store = SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings()) {
            PhoneSettings.applyLaunchSwitches(&$0, environment: ["RR_SOUND": "OFF", "RR_MUSIC": "0", "RR_SFX": "30"])
        }
        #expect(store.effective.sound == switched)
        #expect(store.saved.sound == SoundSettings(), "and isn't saved")
        let host = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings()) {
            HostSettings.applyLaunchSwitches(&$0, environment: ["RR_SOUND": "off"])
        }
        #expect(!host.effective.sound.on && host.saved.sound.on)
    }

    @Test func badSwitchesAreLoggedAndIgnored() {
        var lines: [String] = []
        let s = SoundSettings().withSwitches(sound: "loud", music: "150", sfx: "abc") { lines.append($0) }
        #expect(s == SoundSettings())
        #expect(lines.count == 3)
        #expect(lines.contains("sound switch ignored: RR_MUSIC=150"))
        #expect(lines.contains("sound switch ignored: RR_SFX=abc"))
        #expect(lines.contains("sound switch ignored: RR_SOUND=loud"))
    }

    @Test func oldSettingsLoadSoundDefaults() throws {
        let old = try JSONDecoder().decode(PhoneSettings.self, from: Data(#"{"effects":"full"}"#.utf8))
        #expect(old.effects == .full && old.sound == SoundSettings())
        let host = try JSONDecoder().decode(HostSettings.self, from: Data(#"{"effects":"full"}"#.utf8))
        #expect(host.sound == SoundSettings())
        let corrupt = try JSONDecoder().decode(PhoneSettings.self,
                                               from: Data(#"{"sound":{"on":"yes","master":"abc","music":40,"effects":900}}"#.utf8))
        #expect(corrupt.sound == SoundSettings(music: 40), "each bad field reads as its default")
    }

    /// Stings follow Master × Music: YOU'RE UP falls back to the system sound unless the sting will be heard.
    @Test func stingAudibleNeedsSoundMasterAndMusic() {
        #expect(SoundSettings().stingAudible)
        #expect(!SoundSettings(on: false).stingAudible)
        #expect(!SoundSettings(master: 0).stingAudible)
        #expect(!SoundSettings(music: 0).stingAudible)
        #expect(SoundSettings(effects: 0).stingAudible)
    }

    @Test func soundTextWords() {
        #expect(SoundText.section == "SOUND")
        #expect(SoundText.on == "ON")
        #expect(SoundText.off == "OFF")
        #expect(SoundText.master == "MASTER")
        #expect(SoundText.music == "MUSIC")
        #expect(SoundText.effects == "EFFECTS")
        #expect(SoundText.footer == "Plays along with your own music and follows the device volume.")
        #expect(SoundText.row("MUSIC", 60) == "MUSIC · 60%")
    }

    @Test func soundIsSavedAndSurvivesRelaunch() {
        let d = freshDefaults()
        var store = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        store.update { $0.sound = $0.sound.stepped(.music, by: -10) }
        let relaunched = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings())
        #expect(relaunched.effective.sound.music == 50)
    }

    // ── A SOUND press over launch switches, per field (Task 14b, ruling R15; as MonoGame `ChangeSound`). The touched
    // field steps from the value shown (effective) and goes to both; every other field keeps its saved value on disk and
    // its switched value this launch. Kotlin twin: the same vectors in DeviceSettingsTest. ──

    private func switchedStore(_ d: UserDefaults, _ env: [String: String]) -> SettingsStore<PhoneSettings> {
        SettingsStore(defaults: d, key: PhoneSettings.key, fallback: PhoneSettings()) {
            PhoneSettings.applyLaunchSwitches(&$0, environment: env)
        }
    }

    @Test func masterPressNeverSavesTheMusicSwitch() {
        let d = freshDefaults()
        var store = switchedStore(d, ["RR_MUSIC": "10"])
        #expect(store.saved.sound.music == 60 && store.effective.sound.music == 10)
        store.setSound(store.effective.sound.steppedChange(.master, by: -10))
        #expect(store.saved.sound.master == 70 && store.saved.sound.music == 60)
        #expect(store.effective.sound.master == 70 && store.effective.sound.music == 10)
        #expect(switchedStore(d, [:]).effective.sound.music == 60, "relaunched without the switch: the saved music")
    }

    @Test func musicPressStepsFromTheSwitchedValue() {
        let d = freshDefaults()
        var store = switchedStore(d, ["RR_MUSIC": "10"])
        store.setSound(store.effective.sound.steppedChange(.music, by: 10))
        #expect(store.effective.sound.music == 20 && store.saved.sound.music == 20)
    }

    @Test func musicPressNeverSavesTheSoundOffSwitch() {
        let d = freshDefaults()
        var store = switchedStore(d, ["RR_SOUND": "off"])
        store.setSound(store.effective.sound.steppedChange(.music, by: 10))
        #expect(store.saved.sound.on && !store.effective.sound.on)
        #expect(store.saved.sound.music == 70 && store.effective.sound.music == 70)
    }

    @Test func soundOnPressOverTheOffSwitch() {
        let d = freshDefaults()
        var store = SettingsStore(defaults: d, key: HostSettings.key, fallback: HostSettings()) {
            HostSettings.applyLaunchSwitches(&$0, environment: ["RR_SOUND": "off"])
        }
        store.setSound(.on(true))
        #expect(store.effective.sound.on && store.saved.sound.on)
    }
}
