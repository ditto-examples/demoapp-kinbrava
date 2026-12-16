package com.ditto.runeraid.cocos

import android.util.Log
import com.ditto.runeraid.net.SoundChange
import com.ditto.runeraid.net.SoundSettings
import com.ditto.runeraid.net.SoundSlider
import com.ditto.runeraid.net.SoundText
import com.ditto.runeraid.net.steppedChange
import com.ditto.runeraid.sound.SoundRules
import org.json.JSONObject

/**
 * Game sound on the Cocos player (plan 3, Task 7): Kotlin only says what happened (the SOUND settings, the music for the
 * page on screen, a cue, other audio playing); the shared C++ Director (`cpp/sfx`) in `SoundPlayer.cpp` decides and plays.
 * Repeats of the same settings or music are not sent. Apple's twin is RRNet's `SoundPlayer` fed by `MusicRule`.
 */
data class MusicChoice(val context: Int, val wing: String?) {
    companion object {
        // The RRSFX_MUSIC_* numbers (include/rrsfx.h), as SoundRules names them.
        const val MENU = SoundRules.MUSIC_MENU
        const val RAID_WING = SoundRules.MUSIC_RAID_WING
        const val ARENA = SoundRules.MUSIC_ARENA
        const val TOURNEY_LOBBY = SoundRules.MUSIC_TOURNEY_LOBBY
        const val TOURNEY_MATCH = SoundRules.MUSIC_TOURNEY_MATCH
        const val CHAMPION = SoundRules.MUSIC_CHAMPION
        val MENU_TRACK = MusicChoice(MENU, null)
    }
}

/** Where the commands go: the native player (default) or a test's fake. settings / music: false when not delivered. */
interface SoundSink {
    fun settings(master: Int, music: Int, effects: Int, on: Boolean): Boolean
    fun music(context: Int, wing: String?): Boolean
    fun cue(id: String)
    fun otherAudio(playing: Boolean)
    fun log(on: Boolean)
}

/**
 * The natives on [MainActivity]. The app's runtime can start before the activity loads the native library: such a call
 * is dropped and reported undelivered, so [CocosSound] sends it again next time.
 */
private object NativeSoundSink : SoundSink {
    private inline fun safe(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.i("RRSound", "native sound not ready yet")
        false
    }
    override fun settings(master: Int, music: Int, effects: Int, on: Boolean) = safe { MainActivity.nativeSoundSettings(master, music, effects, on) }
    override fun music(context: Int, wing: String?) = safe { MainActivity.nativeSoundMusic(context, wing.orEmpty()) }
    override fun cue(id: String) { safe { MainActivity.nativeSoundCue(id) } }
    override fun otherAudio(playing: Boolean) { safe { MainActivity.nativeSoundOtherAudio(playing) } }
    override fun log(on: Boolean) { safe { MainActivity.nativeSoundLog(on) } }
}

object CocosSound {
    @Volatile var sink: SoundSink = NativeSoundSink
    private var lastSettings: SoundSettings? = null
    private var lastMusic: MusicChoice? = null

    /** A sting will be heard by the settings (the call alert then plays it instead of the ringtone). */
    val stingAudible: Boolean @Synchronized get() = lastSettings?.stingAudible ?: true

    // Kept (for stingAudible) even when undelivered; sent again until delivered.
    private var settingsDelivered = false

    @Synchronized fun settings(s: SoundSettings) {
        if (s == lastSettings && settingsDelivered) return
        lastSettings = s
        settingsDelivered = sink.settings(s.master, s.music, s.effects, s.on)
    }

    @Synchronized fun music(c: MusicChoice) {
        if (c == lastMusic) return
        lastMusic = if (sink.music(c.context, c.wing)) c else null
    }

    /** MainActivity, once the native library is loaded: deliver the settings a too-early call couldn't. */
    @Synchronized fun nativeReady() {
        lastSettings?.takeIf { !settingsDelivered }?.let { settings(it) }
    }

    fun cue(id: String) = sink.cue(id)
    fun otherAudio(playing: Boolean) = sink.otherAudio(playing)
    fun log(on: Boolean) = sink.log(on)

    @Synchronized internal fun resetForTest() {
        sink = NativeSoundSink
        lastSettings = null
        settingsDelivered = false
        lastMusic = null
    }
}

/**
 * Which music a published snapshot plays. The page → screen reading (JSON) is Cocos's; the rule is the shared
 * `SoundRules.musicForPlayer` (cpp/sfx), and the wing goes with RAID_WING only.
 */
object CocosMusic {
    /** The duel snapshot id of a tournament match (CocosDuelAdapter's). */
    const val TOURNAMENT_ID = "tournament"

    fun duel(tournament: Boolean) =
        play(if (tournament) SoundRules.SCREEN_TOURNAMENT else SoundRules.SCREEN_ARENA, tourneyMatch = tournament)

    fun choice(snapshot: JSONObject, behindSettings: JSONObject?): MusicChoice {
        if (!snapshot.has("page")) {
            // A duel (the Arena's, or a tournament match: mine or one I watch).
            return duel(snapshot.optBoolean("tournament", false) || snapshot.optString("id") == TOURNAMENT_ID)
        }
        return when (snapshot.optString("page")) {
            "SETTINGS" -> behindSettings?.let { choice(it, null) } ?: MusicChoice.MENU_TRACK
            "ARENA" -> play(SoundRules.SCREEN_ARENA)
            "TOURNAMENT" -> play(SoundRules.SCREEN_TOURNAMENT)
            // A room being fought and its results (the wing plays on between rooms, as on Swift); lobby and the run's end: menu.
            "RAID_TABLE" -> play(SoundRules.SCREEN_RAID, raidFighting = snapshot.optString("phase") in setOf("fight", "results"),
                wing = snapshot.optString("wing"))
            else -> play(SoundRules.SCREEN_MENU)
        }
    }

    private fun play(screen: Int, raidFighting: Boolean = false, tourneyMatch: Boolean = false, wing: String? = null): MusicChoice {
        val context = SoundRules.musicForPlayer(screen, raidFighting, tourneyMatch)
        return MusicChoice(context, if (context == SoundRules.MUSIC_RAID_WING) wing else null)
    }

    /** From the published text (a bad one plays the menu track). */
    fun choice(json: String, behindSettings: String?): MusicChoice = try {
        choice(JSONObject(json), behindSettings?.takeIf { it.isNotEmpty() }?.let { JSONObject(it) })
    } catch (e: org.json.JSONException) {
        MusicChoice.MENU_TRACK
    }
}

/**
 * The SOUND section of the Cocos SETTINGS sheet (after GRAPHICS): ON / OFF picks, per slider a `label` row
 * ("MUSIC · 60%") and − / + picks, then the footer note. Actions `sound/on|off`, `sound/<slider>/down|up`; PlayerNavigation
 * renders the rows and saves what [apply] returns. Swift twin: RRNet `SoundSection`.
 */
object CocosSoundSection {
    data class Cell(val text: String, val action: String = "", val selected: Boolean = false, val enabled: Boolean = true)
    data class Row(val style: String, val cells: List<Cell>)

    fun rows(s: SoundSettings): List<Row> = buildList {
        add(Row("picks", listOf(Cell(SoundText.ON, "sound/on", s.on), Cell(SoundText.OFF, "sound/off", !s.on))))
        for (slider in SoundSlider.entries) {
            val v = s.value(slider)
            val key = slider.name.lowercase()
            add(Row("label", listOf(Cell(SoundText.row(SoundText.name(slider), v)))))
            add(Row("picks", listOf(Cell("−", "sound/$key/down", enabled = v > 0), Cell("+", "sound/$key/up", enabled = v < 100))))
        }
        add(Row("note", listOf(Cell(SoundText.FOOTER))))
    }

    /**
     * A SOUND tap as a press: the touched field and its value stepped from [s], the settings shown; null when [action]
     * isn't one. The store saves it per field ([com.ditto.runeraid.net.TableClient.setSound]), so a launch extra on
     * another field is never saved.
     */
    fun apply(action: String, s: SoundSettings): SoundChange? {
        val parts = action.split('/')
        if (parts.firstOrNull() != "sound") return null
        return when {
            parts.size == 2 && parts[1] == "on" -> SoundChange.On(true)
            parts.size == 2 && parts[1] == "off" -> SoundChange.On(false)
            parts.size == 3 -> {
                val slider = SoundSlider.entries.firstOrNull { it.name.equals(parts[1], ignoreCase = true) } ?: return null
                when (parts[2]) {
                    "down" -> s.steppedChange(slider, -SoundRules.SLIDER_STEP)
                    "up" -> s.steppedChange(slider, SoundRules.SLIDER_STEP)
                    else -> null
                }
            }
            else -> null
        }
    }
}
