package com.ditto.runeraid.sound

/**
 * Game sound rules the screens follow: which music a screen plays, and the Arena sting. The rules are the shared
 * `cpp/sfx` (`rrsfx/Rules.h`) through [NativeSfx]; this keeps Kotlin names for its numbers. Swift twin: RRFormat
 * `SoundRules.swift` (`MusicRule`, `ArenaSting`).
 */
object SoundRules {
    // A phone's screen (RRSFX_SCREEN_*).
    const val SCREEN_MENU = 0
    const val SCREEN_RAID = 1
    const val SCREEN_ARENA = 2
    const val SCREEN_TOURNAMENT = 3

    // The host's booth screen (RRSFX_BOOTH_*).
    const val BOOTH_LOBBY = 0
    const val BOOTH_MATCH = 1
    const val BOOTH_CHAMPION = 2

    // Music contexts (RRSFX_MUSIC_*), what the Director takes.
    const val MUSIC_MENU = 0
    const val MUSIC_RAID_WING = 1
    const val MUSIC_ARENA = 2
    const val MUSIC_TOURNEY_LOBBY = 3
    const val MUSIC_TOURNEY_MATCH = 4
    const val MUSIC_CHAMPION = 5

    // An Arena match's first result (RRSFX_ARENA_*).
    const val ARENA_WIN = 0
    const val ARENA_LOSE = 1
    const val ARENA_DRAW = 2

    // The SOUND section's words (RRSFX_WORD_*), for NativeSfx.word.
    const val WORD_SECTION = 0
    const val WORD_ON = 1
    const val WORD_OFF = 2
    const val WORD_MASTER = 3
    const val WORD_MUSIC = 4
    const val WORD_EFFECTS = 5
    const val WORD_FOOTER = 6

    private val defaults = checkNotNull(NativeSfx.defaults()) { "rrsfx defaults: the JVM could not allocate" }
    /** SOUND defaults (percent) and the slider step. */
    val DEFAULT_MASTER: Int = defaults[0]
    val DEFAULT_MUSIC: Int = defaults[1]
    val DEFAULT_EFFECTS: Int = defaults[2]
    val SLIDER_STEP: Int = defaults[3]

    /**
     * A phone's music context: the Raid fight plays its wing (the caller adds the wing); the Arena the Arena track; the
     * Tournament page the lobby track, and my match counting down or live (or one I watch) the match track; else the menu.
     */
    fun musicForPlayer(screen: Int, raidFighting: Boolean, tourneyMatch: Boolean): Int =
        NativeSfx.musicPlayer(screen, raidFighting, tourneyMatch)

    /** The host's: in PVP TOURNAMENT mode its booth screen; otherwise a running Raid room's wing, else the menu. */
    fun musicForHost(tournamentMode: Boolean, booth: Int, raidRunning: Boolean): Int =
        NativeSfx.musicHost(tournamentMode, booth, raidRunning)

    /** WIN → `sting.victory`, LOSE → `sting.defeat`, DRAW (or unknown) → null. */
    fun arenaSting(outcome: Int): String? = NativeSfx.arenaSting(outcome)
}
