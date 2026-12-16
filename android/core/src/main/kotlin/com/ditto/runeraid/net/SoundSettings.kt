package com.ditto.runeraid.net

import com.ditto.runeraid.sound.NativeSfx
import com.ditto.runeraid.sound.SoundRules

// SOUND (game sound spec section 3): Master, Music, Effects 0..100 in steps of 10, and SOUND ON/OFF, per phone, saved with
// SETTINGS and applied live. Thin facade over the shared cpp/sfx rules (defaults, step, switch ranges, words) through
// NativeSfx; prefs stay Kotlin (DeviceSettings). Swift twin: RRFormat's `SoundSettings.swift` (same names and vectors).
// Launch extras `--es sound off|on`, `--ei music <0-100>`, `--ei sfx <0-100>` win for one launch, never saved.

/** A slider on the SOUND section. */
enum class SoundSlider { MASTER, MUSIC, EFFECTS }

data class SoundSettings(
    val on: Boolean = true,
    val master: Int = SoundRules.DEFAULT_MASTER,
    val music: Int = SoundRules.DEFAULT_MUSIC,
    val effects: Int = SoundRules.DEFAULT_EFFECTS,
) {
    /** A sting will be heard: SOUND on and Master and Music above 0 (stings follow Master × Music). */
    val stingAudible: Boolean get() = NativeSfx.stingAudible(on, master, music)

    fun value(slider: SoundSlider): Int = when (slider) {
        SoundSlider.MASTER -> master
        SoundSlider.MUSIC -> music
        SoundSlider.EFFECTS -> effects
    }

    /** One − or + on a slider: ±10 (any delta), clamped to 0..100. */
    fun stepped(slider: SoundSlider, delta: Int): SoundSettings {
        val v = NativeSfx.sliderStep(value(slider), delta)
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
        if (sound != null) {
            when (NativeSfx.parseOn(sound)) {
                1 -> s = s.copy(on = true)
                0 -> s = s.copy(on = false)
                else -> log("sound switch ignored: --es sound $sound")
            }
        }
        if (music != null) {
            if (NativeSfx.pctValid(music)) s = s.copy(music = music) else log("sound switch ignored: --ei music $music")
        }
        if (sfx != null) {
            if (NativeSfx.pctValid(sfx)) s = s.copy(effects = sfx) else log("sound switch ignored: --ei sfx $sfx")
        }
        return s
    }

    companion object {
        /** A saved or typed percentage ("40", " 40 "): 0..100 → the number, anything else → null (the shared parser). */
        fun parsePct(raw: String?): Int? = raw?.let { NativeSfx.parsePct(it) }?.takeIf { it >= 0 }
    }
}

/**
 * One press on the SOUND section: the field the user touched and its new value. [PhoneSettingsStore.setSound] applies it
 * per field, so a launch switch on a field nobody touched is never saved. Swift twin: RRFormat's `SoundChange`.
 */
sealed interface SoundChange {
    data class On(val on: Boolean) : SoundChange
    data class Slider(val slider: SoundSlider, val value: Int) : SoundChange

    /** [s] with this field set; every other field as it was. */
    fun applyTo(s: SoundSettings): SoundSettings = when (this) {
        is On -> s.copy(on = on)
        is Slider -> when (slider) {
            SoundSlider.MASTER -> s.copy(master = value)
            SoundSlider.MUSIC -> s.copy(music = value)
            SoundSlider.EFFECTS -> s.copy(effects = value)
        }
    }
}

/** One − or + on a slider as a press: the slider stepped from [this] (the value shown). */
fun SoundSettings.steppedChange(slider: SoundSlider, delta: Int): SoundChange =
    SoundChange.Slider(slider, stepped(slider, delta).value(slider))

/** The SOUND section's words, read from the shared rules (`rrsfx_word`, `rrsfx_row`). Swift twin: `SoundText`. */
object SoundText {
    val SECTION: String = NativeSfx.word(SoundRules.WORD_SECTION)
    val ON: String = NativeSfx.word(SoundRules.WORD_ON)
    val OFF: String = NativeSfx.word(SoundRules.WORD_OFF)
    val MASTER: String = NativeSfx.word(SoundRules.WORD_MASTER)
    val MUSIC: String = NativeSfx.word(SoundRules.WORD_MUSIC)
    val EFFECTS: String = NativeSfx.word(SoundRules.WORD_EFFECTS)
    val FOOTER: String = NativeSfx.word(SoundRules.WORD_FOOTER)
    fun row(name: String, pct: Int): String = NativeSfx.row(name, pct)
    fun name(slider: SoundSlider): String = when (slider) {
        SoundSlider.MASTER -> MASTER
        SoundSlider.MUSIC -> MUSIC
        SoundSlider.EFFECTS -> EFFECTS
    }
}
