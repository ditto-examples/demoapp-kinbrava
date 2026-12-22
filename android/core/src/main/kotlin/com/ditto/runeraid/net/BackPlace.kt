package com.ditto.runeraid.net

/**
 * Where a screen's back button returns to: its word after the chevron ("‹ MENU") and what TalkBack says ("Back to the
 * menu"). Every screen the Cocos player leaves (SETTINGS, MY CODES, LEADERBOARD, the mesh graph, the spellbook and the
 * lobbies) goes back with one of these (2026-12-17: one standard back button, no CLOSE).
 *
 * Swift twin: `BackPlace` (RRFormat), same words for the shared places (where a page goes back to is the Cocos
 * player's `CocosBack`, so Swift's `BackPlace.phone` has no twin here). [SETTINGS] is the Cocos player's own: its
 * MY CODES, LEADERBOARD and mesh graph open over SETTINGS and go back to it, where the Swift phone closes SETTINGS first.
 */
enum class BackPlace(
    /** The word after the chevron. */
    val title: String,
) {
    /** The host's menu, or the phone's Main screen. */
    MENU("MENU"),
    /** The tutorial options above the class guide. */
    TUTORIAL("TUTORIAL"),
    /** The host's table screen in RAID mode. */
    RAID("RAID"),
    /** The host's table screen in PVP TOURNAMENT mode (on the phone: the Tournament page, from watching a match). */
    TOURNAMENT("TOURNAMENT"),
    /** A phone's lobby (Raid join, Arena, Tournament). */
    LOBBY("LOBBY"),
    /** A phone's Raid fight or its results, or the Arena / tournament match under SETTINGS. */
    GAME("GAME"),
    /** The Cocos player's SETTINGS (System Configuration), under MY CODES, LEADERBOARD and the mesh graph. */
    SETTINGS("SETTINGS");

    /** The accessibility label. */
    val spoken: String get() = "Back to the ${title.lowercase()}"
}
