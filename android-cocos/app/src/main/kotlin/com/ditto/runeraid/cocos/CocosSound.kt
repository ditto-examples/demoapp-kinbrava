package com.ditto.runeraid.cocos

import android.util.Log
import com.ditto.runeraid.net.SoundSettings
import org.json.JSONObject

/**
 * Game sound on the Cocos player (plan 3, Task 7): Kotlin only says what happened (the SOUND settings, the music for the
 * page on screen, a cue, other audio playing); the shared C++ Director (`cpp/sfx`) in `SoundPlayer.cpp` decides and plays.
 * Repeats of the same settings or music are not sent. Apple's twin is RRNet's `SoundPlayer` fed by `MusicRule`.
 */
data class MusicChoice(val context: Int, val wing: String?) {
    companion object {
        // The RRSFX_MUSIC_* numbers (include/rrsfx.h).
        const val MENU = 0
        const val RAID_WING = 1
        const val ARENA = 2
        const val TOURNEY_LOBBY = 3
        const val TOURNEY_MATCH = 4
        const val CHAMPION = 5
        val MENU_TRACK = MusicChoice(MENU, null)
    }
}

/** Where the commands go: the native player (default) or a test's fake. */
interface SoundSink {
    fun settings(master: Int, music: Int, effects: Int, on: Boolean)
    fun music(context: Int, wing: String?)
    fun cue(id: String)
    fun otherAudio(playing: Boolean)
    fun log(on: Boolean)
}

/** The natives on [MainActivity]; a call before the native library is loaded is dropped with a log line. */
private object NativeSoundSink : SoundSink {
    private inline fun safe(block: () -> Unit) {
        try { block() } catch (e: UnsatisfiedLinkError) { Log.w("RRSound", "native sound not ready: ${e.message}") }
    }
    override fun settings(master: Int, music: Int, effects: Int, on: Boolean) = safe { MainActivity.nativeSoundSettings(master, music, effects, on) }
    override fun music(context: Int, wing: String?) = safe { MainActivity.nativeSoundMusic(context, wing.orEmpty()) }
    override fun cue(id: String) = safe { MainActivity.nativeSoundCue(id) }
    override fun otherAudio(playing: Boolean) = safe { MainActivity.nativeSoundOtherAudio(playing) }
    override fun log(on: Boolean) = safe { MainActivity.nativeSoundLog(on) }
}

object CocosSound {
    @Volatile var sink: SoundSink = NativeSoundSink
    private var lastSettings: SoundSettings? = null
    private var lastMusic: MusicChoice? = null

    /** SOUND is ON (the call alert then plays its sting instead of the ringtone). */
    val soundOn: Boolean @Synchronized get() = lastSettings?.on ?: true

    @Synchronized fun settings(s: SoundSettings) {
        if (s == lastSettings) return
        lastSettings = s
        sink.settings(s.master, s.music, s.effects, s.on)
    }

    @Synchronized fun music(c: MusicChoice) {
        if (c == lastMusic) return
        lastMusic = c
        sink.music(c.context, c.wing)
    }

    fun cue(id: String) = sink.cue(id)
    fun otherAudio(playing: Boolean) = sink.otherAudio(playing)
    fun log(on: Boolean) = sink.log(on)

    @Synchronized internal fun resetForTest() {
        sink = NativeSoundSink
        lastSettings = null
        lastMusic = null
    }
}

/** Which music a published snapshot plays (the plan's Decisions table, phone rows). */
object CocosMusic {
    /** The duel snapshot id of a tournament match (CocosDuelAdapter's). */
    const val TOURNAMENT_ID = "tournament"

    fun duel(tournament: Boolean) = MusicChoice(if (tournament) MusicChoice.TOURNEY_MATCH else MusicChoice.ARENA, null)

    fun choice(snapshot: JSONObject, behindSettings: JSONObject?): MusicChoice {
        if (!snapshot.has("page")) {
            // A duel (the Arena's, or a tournament match: mine or one I watch).
            return duel(snapshot.optBoolean("tournament", false) || snapshot.optString("id") == TOURNAMENT_ID)
        }
        return when (snapshot.optString("page")) {
            "SETTINGS" -> behindSettings?.let { choice(it, null) } ?: MusicChoice.MENU_TRACK
            "ARENA" -> MusicChoice(MusicChoice.ARENA, null)
            "TOURNAMENT" -> MusicChoice(MusicChoice.TOURNEY_LOBBY, null)
            "RAID_TABLE" ->
                if (snapshot.optString("phase") == "fight") MusicChoice(MusicChoice.RAID_WING, snapshot.optString("wing"))
                else MusicChoice.MENU_TRACK
            else -> MusicChoice.MENU_TRACK
        }
    }

    /** From the published text (a bad one plays the menu track). */
    fun choice(json: String, behindSettings: String?): MusicChoice = try {
        choice(JSONObject(json), behindSettings?.takeIf { it.isNotEmpty() }?.let { JSONObject(it) })
    } catch (e: org.json.JSONException) {
        MusicChoice.MENU_TRACK
    }
}
