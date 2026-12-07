package com.ditto.runeraid.net

/**
 * The player apps' Main screen (after the launch splash): its buttons, and which of the top screens shows.
 * Swift twin: `MainMenu` (RRFormat), same rule, text and test vectors.
 *
 * Settings (System Configuration) and the Presence Viewer (the mesh graph) open only from the Main screen; the Raid
 * and Arena lobbies have a way back to it instead.
 */
object MainMenu {
    /**
     * The four top screens: the Main screen, Raid (join, lobby, fight, results), the Arena (lobby to result) and the PvP
     * Tournament's lobby (registration).
     */
    enum class Screen(
        /** The mode next to the brand in a lobby's header; null on the Main screen. */
        val header: String?,
    ) {
        MENU(null), RAID("RAID · WITH A HOST"), ARENA("ARENA PVP · NO HOST"), TOURNAMENT("PVP TOURNAMENT · WITH A HOST")
    }

    /**
     * The Main screen's buttons, top to bottom. [icon]: the button's pixel art (art/icons, installed by
     * `install_art.py`). [opens]: DEMO is shown but does nothing yet.
     */
    enum class Item(val title: String, val icon: String, val opens: Boolean = true) {
        DEMO("DEMO", "menu_demo", opens = false), RAID("RAID W/HOST", "mode_raid"), ARENA("ARENA PVP", "mode_arena"),
        TOURNAMENT("TOURNAMENT", "menu_tournament"),
        LEADERBOARDS("LEADERBOARDS", "menu_leaderboards"), SETTINGS("SETTINGS", "cog"), PRESENCE("PRESENCE VIEWER", "presence"),
    }

    /**
     * The screen to show. The player's choice, except that play in progress always shows: an Arena match (created,
     * joined, the look-only mock) first, then a Raid table being joined or joined (a test switch, bot mode). So a
     * launch switch or a bot never leaves the phone on the Main screen while it plays.
     */
    fun screen(chosen: Screen, atTable: Boolean, inMatch: Boolean): Screen = when {
        inMatch -> Screen.ARENA
        atTable -> Screen.RAID
        else -> chosen
    }

    /**
     * The lobby has a way back to the Main screen: the Raid join screen, also while it looks for the table or connects
     * (going back gives that up), but not once [seated] at a table (LEAVE is the way out, back to the Raid join
     * screen), and the Arena lobby (not while a match is waiting or on: Cancel and "Back to the lobby" lead back to
     * it). So after a raid or a match the player lands in that mode's lobby, one tap from the Main screen. The
     * Tournament lobby has one (a registration is a document, so leaving the lobby keeps it), except while my match
     * counts down or is live ([inTourneyDuel], phase 4): going back would stop it. While it is only called or ready, and
     * after the result, back works.
     */
    fun canGoBack(screen: Screen, seated: Boolean, inMatch: Boolean, inTourneyDuel: Boolean = false): Boolean = when (screen) {
        Screen.MENU -> false
        Screen.RAID -> !seated
        Screen.ARENA -> !inMatch
        Screen.TOURNAMENT -> !inTourneyDuel
    }
}
