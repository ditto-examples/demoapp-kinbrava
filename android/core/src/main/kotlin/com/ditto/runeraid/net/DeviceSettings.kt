package com.ditto.runeraid.net

import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.LocalClaims
import com.ditto.runeraid.stats.RecordKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// System Configuration (docs/superpowers/specs/2026-11-20-settings-events-stats-design.md, project 1):
// what the cog's screen saves on this phone (SharedPreferences "runeraid"), and the launch extras that win
// over it for one launch without being saved. Twin of RRFormat's DeviceSettings.swift.

/** The few SharedPreferences calls the settings need, so they can be unit tested on the JVM. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun remove(keys: Collection<String>)
}

/** Event mode: off by default. A label only (discovery stays on `_id.eventId = "dev"`). */
data class EventSettings(val enabled: Boolean = false, val name: String = "", val tableLabel: String = "") {
    /** The event name others see: trimmed, null when event mode is off or the name is blank. */
    val eventName: String? get() = if (enabled) clean(name) else null
    /** Host only: the table label others see. */
    val table: String? get() = if (enabled) clean(tableLabel) else null

    companion object {
        const val MAX_LENGTH = 24

        /** Trimmed and at most [MAX_LENGTH] characters; null when blank. */
        fun clean(raw: String?): String? = raw?.trim()?.take(MAX_LENGTH)?.takeIf { it.isNotEmpty() }
    }
}

/** "Table 4 · DevCon": what a phone shows for the table it's at (either part may be missing). */
object TableEventLabel {
    fun text(table: String?, event: String?): String? =
        listOfNotNull(EventSettings.clean(table), EventSettings.clean(event)).takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** The event name and table label a host shares (the `tables` document's `eventName` / `tableLabel`; "" = none). */
data class TableEvent(val eventName: String? = null, val tableLabel: String? = null) {
    companion object {
        /** From the document's raw strings: trimmed, "" = none. */
        fun of(eventName: String?, tableLabel: String?) = TableEvent(EventSettings.clean(eventName), EventSettings.clean(tableLabel))
    }
}

/**
 * How much decorative motion the fight shows (docs/superpowers/specs/2026-11-22-android-fight-performance-design.md,
 * "Decided 1"): [AUTO] follows Game Mode (full effects only in performance mode), [FULL] and [REDUCED] force it, for demos
 * and A/B measurement. The SETTINGS page shows it as GRAPHICS. Swift twin: `EffectsChoice` in RRFormat (same names and
 * the same [hint] / [FOOTER] words, pinned by both platforms' tests; there, as Apple has no Game Mode, AUTO is full unless
 * Low Power Mode or heat call for less, and Reduce Motion always reduces, whatever the pick). The words aren't in `cpp/`:
 * this settings page is built in Kotlin, which can't reach the C++ module's words.
 */
enum class EffectsChoice(val hint: String) {
    AUTO("fits the device"), FULL("every effect"), REDUCED("fewer effects");

    companion object {
        /** The line under the picks on both platforms. */
        const val FOOTER = "Reduced effects keep every number and warning visible."

        /** The launch switch `--es effects auto|full|reduced`; null for anything else. */
        fun fromArg(arg: String?): EffectsChoice? = entries.firstOrNull { it.name.equals(arg?.trim(), ignoreCase = true) }
    }
}

/** A phone's saved System Configuration (bot mode is saved on its own: [BotModeStore]). */
data class PhoneSettings(
    val event: EventSettings = EventSettings(),
    val effects: EffectsChoice = EffectsChoice.AUTO,
    val sound: SoundSettings = SoundSettings(),
)

/**
 * Saved settings plus this launch's switches (`--es event Name`, `--es effects reduced`). [effective] is what the app
 * uses; [saved] is what's on disk. A launch switch changes only [effective] ([launchOverride]); a change from the screen
 * goes to both.
 */
class PhoneSettingsStore(private val store: KeyValueStore, launchEvent: String? = null) {
    var saved: PhoneSettings = load()
        private set
    private val _effective = MutableStateFlow(if (launchEvent != null) saved.copy(event = saved.event.copy(enabled = true, name = launchEvent)) else saved)
    val effective: StateFlow<PhoneSettings> = _effective.asStateFlow()

    /** A launch switch: applied now, for this launch only, never saved. */
    fun launchOverride(change: (PhoneSettings) -> PhoneSettings) {
        _effective.value = change(_effective.value)
    }

    /** A change from the screen: applied now and saved. */
    fun update(change: (PhoneSettings) -> PhoneSettings) {
        _effective.value = change(_effective.value)
        saved = change(saved)
        store.putString(EVENT_ENABLED, if (saved.event.enabled) "1" else "0")
        store.putString(EVENT_NAME, saved.event.name)
        store.putString(EFFECTS, saved.effects.name)
        store.putString(SOUND_ON, if (saved.sound.on) "1" else "0")
        store.putString(SOUND_MASTER, saved.sound.master.toString())
        store.putString(SOUND_MUSIC, saved.sound.music.toString())
        store.putString(SOUND_EFFECTS, saved.sound.effects.toString())
    }

    /**
     * A SOUND press from the screen, per field (ruling R15, as MonoGame `ChangeSound` and Swift `SettingsStore.setSound`):
     * the touched field is saved and applied at once; every other field keeps its saved value on disk and its switched
     * value this launch, so a launch extra (`--es sound`, `--ei music`, `--ei sfx`) on a field nobody touched is never
     * saved. By [setEffects]' rule, nothing is written when both already match.
     */
    fun setSound(change: SoundChange) {
        if (change.applyTo(saved.sound) != saved.sound || change.applyTo(_effective.value.sound) != _effective.value.sound)
            update { it.copy(sound = change.applyTo(it.sound)) }
    }

    /**
     * The effects choice from the screen (saved, applied at once). Compared with what is saved, not with what is in effect:
     * a tap that equals a one-launch `--es effects` override still has to be saved, and a tap on the saved choice while
     * an override is on still has to apply now. Nothing is written when both already match.
     */
    fun setEffects(choice: EffectsChoice) {
        if (choice != saved.effects || choice != _effective.value.effects) update { it.copy(effects = choice) }
    }

    private fun load(): PhoneSettings =
        PhoneSettings(
            EventSettings(enabled = store.getString(EVENT_ENABLED) == "1", name = store.getString(EVENT_NAME) ?: ""),
            effects = EffectsChoice.entries.firstOrNull { it.name == store.getString(EFFECTS) } ?: EffectsChoice.AUTO,
            sound = loadSound(),
        )

    /** Each SOUND key on its own: missing or unparsable (or out of 0..100) = its default. */
    private fun loadSound(): SoundSettings {
        val d = SoundSettings()
        fun pct(key: String, fallback: Int) = SoundSettings.parsePct(store.getString(key)) ?: fallback
        return SoundSettings(
            on = when (store.getString(SOUND_ON)) { "1" -> true; "0" -> false; else -> d.on },
            master = pct(SOUND_MASTER, d.master),
            music = pct(SOUND_MUSIC, d.music),
            effects = pct(SOUND_EFFECTS, d.effects),
        )
    }

    companion object {
        const val EVENT_ENABLED = "eventEnabled"
        const val EVENT_NAME = "eventName"
        /** [EffectsChoice] by name; missing = AUTO. */
        const val EFFECTS = "effects"
        /** SOUND: "1" / "0", and the three sliders as 0..100; missing or bad = the [SoundSettings] default. */
        const val SOUND_ON = "soundOn"
        const val SOUND_MASTER = "soundMaster"
        const val SOUND_MUSIC = "soundMusic"
        const val SOUND_EFFECTS = "soundEffects"
    }
}

/** Bot mode, remembered until turned off ([BotSettings]; join code null = the nearest table). */
class BotModeStore(private val store: KeyValueStore) {
    fun load(): BotSettings? {
        val skill = store.getString(SKILL)?.let { name -> BotSkill.entries.firstOrNull { it.name == name } } ?: return null
        return BotSettings(skill, store.getString(CLASS) ?: "warrior", store.getString(JOIN))
    }

    fun save(s: BotSettings) {
        store.putString(SKILL, s.skill.name)
        store.putString(CLASS, s.classId)
        store.putString(JOIN, s.joinCode)
    }

    fun clear() = store.remove(KEYS)

    companion object {
        private const val SKILL = "botSkill"
        private const val CLASS = "botClass"
        private const val JOIN = "botJoin"
        val KEYS = listOf(SKILL, CLASS, JOIN)
    }
}

/**
 * This device's own claim codes from past runs and Arena matches, with the player's own row ([LocalClaim], JSON under
 * [KEY]), and the code waiting for the next run ([NEXT_KEY]). Never synced: only the codes' hashes leave the phone.
 * CLEAR PLAYERS FROM DEVICE removes them with the heroes. Twin of RRFormat's `ClaimCodeHistory`.
 */
object ClaimCodeHistory {
    const val KEY = "claimCodes"
    const val NEXT_KEY = "claimCodeNext"

    /** Every saved entry, oldest first. */
    fun entries(store: KeyValueStore): List<LocalClaim> = LocalClaims.fromJson(store.getString(KEY)?.takeIf { it.trimStart().startsWith("[") })

    /** The codes, oldest first (an early build saved plain lines). */
    fun codes(store: KeyValueStore): List<String> {
        val raw = store.getString(KEY) ?: return emptyList()
        return if (raw.trimStart().startsWith("[")) entries(store).map { it.code } else raw.split('\n').filter { it.isNotEmpty() }
    }

    fun save(store: KeyValueStore, list: List<LocalClaim>) = store.putString(KEY, LocalClaims.toJson(list))

    fun clear(store: KeyValueStore) = store.remove(listOf(KEY, NEXT_KEY, ClaimBook.NEXT_RUN_KEY))
}

/**
 * This phone's claim codes (spec project 2, "Claim codes are secret"): the phone makes each code and keeps it; only
 * its hash goes out (Raid: in Hello; Arena: in the phone's own `arenaResults` record).
 *
 * Raid: a fresh code for every run, never reused. [nextCode] is the code for the run this phone joins next (made and
 * saved on first use, so a phone restarted mid-run keeps the hash its host has). When a run starts, [startRun] commits
 * the code to that run id ([NEXT_RUN_KEY]) and saves it with the player's row unless the phone is a bot. After that
 * the code belongs to that run only: [finishRun] (that run's results) adds the result and moves on to a fresh code,
 * [leftRun] (the phone left mid-run) moves on too, and a code committed to another run is never used for a new one
 * ([startRun] makes a fresh one; the caller says Hello again). Arena: [addArena] makes a fresh code per match.
 * Callers hash off the main thread. Twin of RRFormat's `ClaimBook`.
 */
class ClaimBook(private val store: KeyValueStore, private val generate: () -> String = { ClaimCode.generate() }) {
    /** The code for the next (or current) run; made and saved if there is none. */
    val nextCode: String
        get() = store.getString(ClaimCodeHistory.NEXT_KEY)?.takeIf { ClaimCode.isValid(it) }
            ?: generate().also { store.putString(ClaimCodeHistory.NEXT_KEY, it); store.remove(listOf(NEXT_RUN_KEY)) }

    val entries: List<LocalClaim> get() = ClaimCodeHistory.entries(store)

    private fun tag(runId: String) = runId.ifEmpty { "?" }
    private val committedRun: String get() = store.getString(NEXT_RUN_KEY).orEmpty()

    private fun rotate() {
        store.putString(ClaimCodeHistory.NEXT_KEY, generate())
        store.remove(listOf(NEXT_RUN_KEY))
    }

    /**
     * The run started (the first PhaseChange with its run id): the current code is committed to it and, unless the
     * phone is a bot ([keep] false: bots get no code), saved with the player's row. A code committed to another run (the
     * phone left it early, or played it as a bot) is never reused: the new run gets a fresh code, and the caller says
     * Hello again so the host has its hash (compare [nextCode] before and after).
     */
    fun startRun(runId: String, keep: Boolean = true, hostCode: String, heroId: String, characterName: String, classId: String,
                 portraitId: Int, eventName: String?, tableLabel: String?, atMs: Long): LocalClaim? {
        nextCode
        val committed = committedRun
        if (committed.isNotEmpty() && committed != tag(runId)) rotate()
        val code = nextCode
        store.putString(NEXT_RUN_KEY, tag(runId))
        if (!keep) return null
        val list = entries
        list.firstOrNull { it.code == code }?.let { return it }
        val entry = LocalClaim(code = code, kind = RecordKind.RUN.wire, recordId = runId, hostCode = hostCode, heroId = heroId,
            characterName = characterName, classId = classId, portraitId = portraitId, eventName = eventName,
            tableLabel = tableLabel, atMs = atMs)
        ClaimCodeHistory.save(store, LocalClaims.upsert(list, entry))
        return entry
    }

    /**
     * Run [runId]'s results: the entry for its code gets them, and the next run gets a fresh code. Nothing happens for a
     * run the code isn't committed to (this phone never saw it start, or it's another run's results). Returns the
     * finished entry (null for a bot run, which has none).
     */
    fun finishRun(runId: String, outcome: String, score: Int, damage: Int?, healing: Int?, saves: Int?): LocalClaim? {
        if (committedRun != tag(runId)) return null
        val code = nextCode
        val list = entries
        val done = list.firstOrNull { it.code == code && it.kind == RecordKind.RUN.wire }?.let { old ->
            old.copy(outcome = outcome, score = score, damage = damage ?: old.damage, healing = healing ?: old.healing,
                saves = saves ?: old.saves).also { ClaimCodeHistory.save(store, LocalClaims.upsert(list, it)) }
        }
        rotate()
        return done
    }

    /** The phone left a run before its results: its code stays with that run, and the next run gets a fresh one. */
    fun leftRun() {
        if (committedRun.isNotEmpty()) rotate()
    }

    /** An Arena match ended: a fresh code for it, saved with the player's side. */
    fun addArena(matchId: String, heroId: String, characterName: String, classId: String, portraitId: Int, eventName: String?,
                 outcome: String, hpLeft: Int, damage: Int, opponentName: String, atMs: Long): LocalClaim {
        val entry = LocalClaim(code = generate(), kind = RecordKind.ARENA.wire, recordId = matchId, heroId = heroId,
            characterName = characterName, classId = classId, portraitId = portraitId, eventName = eventName, atMs = atMs,
            outcome = outcome, damage = damage, hpLeft = hpLeft, opponentName = opponentName)
        ClaimCodeHistory.save(store, LocalClaims.upsert(entries, entry))
        return entry
    }

    companion object {
        /** The run the current [nextCode] is committed to ("?" = a run with no id, from an older host). */
        const val NEXT_RUN_KEY = "claimCodeNextRun"
    }
}

/**
 * CLEAR PLAYERS FROM DEVICE, the saved part: every hero, the selected hero, bot mode, the past claim codes and
 * the remembered join code go, and the phone gets a fresh player id (hosts key seats by it, so the next person
 * can't reclaim the last person's seat mid-raid); network, event and the device code stay. The app also leaves any table or Arena match
 * and forgets the heroes in memory ([CharacterRoster.removeAll]).
 */
object PlayerReset {
    val playerKeys: List<String> = listOf("characters", "selectedCharacter", "lastJoinCode") + BotModeStore.KEYS
    /** This install's player id (Hello / ArenaHello `player_id`), 16 random bytes as hex. */
    const val PLAYER_ID_KEY = "playerId"

    fun clearSaved(store: KeyValueStore) {
        store.remove(playerKeys)
        ClaimCodeHistory.clear(store)
        store.putString(PLAYER_ID_KEY, newPlayerIdHex())
    }

    /** A new random player id, as hex. */
    fun newPlayerIdHex(): String = kotlin.random.Random.nextBytes(16).joinToString("") { "%02x".format(it) }
}
