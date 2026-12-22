package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.BackPlace
import org.json.JSONObject

/**
 * The Cocos player's standard back button (2026-12-17: "only back buttons", no CLOSE): every page that can be left
 * carries `"back": {"shown", "word", "spoken"}`, which C++ draws top left as `‹ WORD` in gold (`player::kit::backButton`,
 * PlayerWidgets.h) with the `ui.back` cue. The word names the page [PlayerNavigation.back] really returns to ([target]
 * is the one rule for both), so the button and the system Back gesture go to the same place; where Back is blocked
 * ([shown] false) no button is drawn. The Tournament page sends its own `back` (CocosTournamentScreen, Decision 5).
 */
internal object CocosBack {
    /** Where each page's Back returns: PlayerNavigation's remembered return pages. */
    data class Returns(
        val board: String = "MENU",
        val lobby: String = "MENU",
        val overlay: String = "MENU",
        val presence: String = "MENU",
        val backToTutorial: Boolean = false,
    )

    /** The page Back goes to from [page]. */
    fun target(page: String, returns: Returns): String = when (page) {
        "CODES", "LEADERBOARDS" -> returns.board
        "HERO" -> returns.lobby
        "SETTINGS" -> returns.overlay
        "PRESENCE" -> returns.presence
        "TUTORIAL" -> if (returns.backToTutorial) "TUTORIAL" else "MENU"
        else -> "MENU"
    }

    /** Back does nothing on [page]: the Raid page while the table is connected (LEAVE is the way out). */
    fun blocked(page: String, raidConnected: Boolean): Boolean = page == "RAID" && raidConnected

    /**
     * What a Back press did: went somewhere ([MOVED], stopping watching included), was swallowed ([BLOCKED]: my
     * tournament duel, a connected Raid table) or is the system's (the Main screen: the activity's own Back).
     */
    enum class Press { MOVED, BLOCKED, NONE }

    /** [PlayerNavigation.back]'s outcome on [page], given the tournament's [nav] (already applied) for it. */
    fun press(page: String, nav: CocosTournamentBack.Nav, raidConnected: Boolean): Press = when {
        page == "MENU" -> Press.NONE
        nav == CocosTournamentBack.Nav.PUBLISH_AND_STAY -> Press.MOVED
        nav == CocosTournamentBack.Nav.STAY -> Press.BLOCKED
        blocked(page, raidConnected) -> Press.BLOCKED
        else -> Press.MOVED
    }

    /**
     * The system Back gesture or key: true when the app took it (the activity stays); `ui.back` plays only when Back
     * went somewhere, so a blocked Back is silent, as on Swift, where the gesture is blocked outright.
     */
    fun systemBack(press: Press, cue: (String) -> Unit): Boolean {
        if (press == Press.MOVED) cue("ui.back")
        return press != Press.NONE
    }

    /**
     * The place for a return [target] page: the Main screen, SETTINGS, or a mode's page, which is the GAME while a Raid
     * room shows ([raidInRoom]) or a match sits under SETTINGS ([overMatch]), else that mode's LOBBY.
     */
    fun place(target: String, raidInRoom: Boolean = false, overMatch: Boolean = false): BackPlace = when (target) {
        "MENU" -> BackPlace.MENU
        "TUTORIAL" -> BackPlace.TUTORIAL
        "SETTINGS" -> BackPlace.SETTINGS
        "RAID" -> if (raidInRoom) BackPlace.GAME else BackPlace.LOBBY
        "ARENA", TOURNAMENT_PAGE -> if (overMatch) BackPlace.GAME else BackPlace.LOBBY
        else -> BackPlace.LOBBY
    }

    /** The page JSON's `back` object; [spoken] overrides TalkBack's label. */
    fun json(place: BackPlace, spoken: String = place.spoken, shown: Boolean = true): JSONObject =
        JSONObject().put("shown", shown).put("word", place.title).put("spoken", spoken)

    /** [page]'s `back` object ([PlayerNavigation]'s `backJson`). */
    fun forPage(page: String, returns: Returns, raidConnected: Boolean = false, raidInRoom: Boolean = false,
                overMatch: Boolean = false): JSONObject =
        json(place(target(page, returns), raidInRoom, overMatch = page == "SETTINGS" && overMatch),
            shown = !blocked(page, raidConnected))

    /** TalkBack while watching: what Back does, then where the page stays ("Stop watching, back to the tournament"). */
    fun watchingSpoken(stopWatching: String): String =
        "$stopWatching, ${BackPlace.TOURNAMENT.spoken.replaceFirstChar { it.lowercase() }}"
}
