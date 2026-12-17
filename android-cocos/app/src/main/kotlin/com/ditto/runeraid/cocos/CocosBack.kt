package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.BackPlace
import org.json.JSONObject

/**
 * The Cocos player's standard back button (2026-12-17: "only back buttons", no CLOSE): every page that can be left
 * carries `"back": {"word", "spoken"}`, which C++ draws top left as `‹ WORD` in gold (`player::kit::backButton`,
 * PlayerWidgets.h) with the `ui.back` cue. The word names the page [PlayerNavigation.back] really returns to, so the
 * button and the system Back gesture go to the same place.
 */
internal object CocosBack {
    /**
     * The place for a return [target] page: the Main screen, SETTINGS, or a mode's page, which is the GAME while a Raid
     * room shows ([raidInRoom]) or a match sits under SETTINGS ([overMatch]), else that mode's LOBBY.
     */
    fun place(target: String, raidInRoom: Boolean = false, overMatch: Boolean = false): BackPlace = when (target) {
        "MENU" -> BackPlace.MENU
        "SETTINGS" -> BackPlace.SETTINGS
        "RAID" -> if (raidInRoom) BackPlace.GAME else BackPlace.LOBBY
        "ARENA", TOURNAMENT_PAGE -> if (overMatch) BackPlace.GAME else BackPlace.LOBBY
        else -> BackPlace.LOBBY
    }

    /** The page JSON's `back` object; [spoken] overrides TalkBack's label (watching: "Stop watching"). */
    fun json(place: BackPlace, spoken: String = place.spoken): JSONObject =
        JSONObject().put("word", place.title).put("spoken", spoken)
}
