package com.ditto.runeraid.net

// SOUND (game sound spec section 3): Master, Music, Effects 0..100 in steps of 10, and SOUND ON/OFF, per phone, saved with
// SETTINGS and applied live. Twin of RRFormat's `SoundSettings.swift` (same names, words and test vectors). Launch extras
// `--es sound off|on`, `--ei music <0-100>`, `--ei sfx <0-100>` win for one launch, never saved.

/** A slider on the SOUND section. */
enum class SoundSlider { MASTER, MUSIC, EFFECTS }

data class SoundSettings(val on: Boolean = true, val master: Int = 80, val music: Int = 60, val effects: Int = 80) {
    /** A sting will be heard: SOUND on and Master and Music above 0 (stings follow Master × Music). Swift twin. */
    val stingAudible: Boolean get() = on && master > 0 && music > 0

    fun value(slider: SoundSlider): Int = when (slider) {
        SoundSlider.MASTER -> master
        SoundSlider.MUSIC -> music
        SoundSlider.EFFECTS -> effects
    }

    /** One − or + on a slider: ±10 (any delta), clamped to 0..100. */
    fun stepped(slider: SoundSlider, delta: Int): SoundSettings {
        val v = (value(slider) + delta).coerceIn(0, 100)
        return when (slider) {
            SoundSlider.MASTER -> copy(master = v)
            SoundSlider.MUSIC -> copy(music = v)
            SoundSlider.EFFECTS -> copy(effects = v)
        }
    }

    /**
     * The launch extras: [sound] on/off (any case), [music] / [sfx] 0..100 (from `--ei`). Anything else is logged as
     * "sound switch ignored: --ei music 150" and ignored.
     */
    fun withSwitches(sound: String?, music: Int?, sfx: Int?, log: (String) -> Unit): SoundSettings {
        var s = this
        when (sound?.trim()?.lowercase()) {
            null -> {}
            "on" -> s = s.copy(on = true)
            "off" -> s = s.copy(on = false)
            else -> log("sound switch ignored: --es sound $sound")
        }
        if (music != null) {
            if (music in 0..100) s = s.copy(music = music) else log("sound switch ignored: --ei music $music")
        }
        if (sfx != null) {
            if (sfx in 0..100) s = s.copy(effects = sfx) else log("sound switch ignored: --ei sfx $sfx")
        }
        return s
    }
}

/** The SOUND section's words. Swift twin: `SoundText` (same words, pinned by both platforms' tests). */
object SoundText {
    const val SECTION = "SOUND"
    const val ON = "ON"
    const val OFF = "OFF"
    const val MASTER = "MASTER"
    const val MUSIC = "MUSIC"
    const val EFFECTS = "EFFECTS"
    const val FOOTER = "Plays along with your own music and follows the device volume."
    fun row(name: String, pct: Int): String = "$name · $pct%"
    fun name(slider: SoundSlider): String = when (slider) {
        SoundSlider.MASTER -> MASTER
        SoundSlider.MUSIC -> MUSIC
        SoundSlider.EFFECTS -> EFFECTS
    }
}
