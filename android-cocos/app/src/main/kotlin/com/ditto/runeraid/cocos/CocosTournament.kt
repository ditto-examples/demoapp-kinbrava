package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DuelSource
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.KeyValueStore
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.PlayerReset
import com.ditto.runeraid.net.TournamentSwitch
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchView
import kotlinx.coroutines.flow.StateFlow

/**
 * The PvP Tournament as the Cocos player's pages see it: the seam between [PlayerNavigation] (`main`, both flavors) and
 * the Kotlin tournament clients (android/net `TournamentClient` + `TourneyMatchClient`), which only the kotlinDitto flavor
 * has (`KotlinDittoTournament` there). The cppDitto flavor passes none, and the player shows no TOURNAMENT button.
 * Every member is the client's own: the words and rules stay in the shared C++ rules and android/core; Cocos draws and reports taps.
 * Calls are made on the main thread (the client hops there itself).
 */
interface CocosTournament {
    /** The lobby, status, ladder, notice and watching flag (`TournamentClient.state`). */
    val state: StateFlow<TournamentUiState>
    /** This phone's match as the tournament page shows it (`TourneyMatchClient.view`). */
    val match: StateFlow<TourneyMatchView>
    /** The duel screen's source for a called / live / watched match (`TourneyMatchClient`, a [DuelSource]). */
    val duel: DuelSource
    /** `--ez tourneyWatch true` (this launch): press WATCH whenever the ladder offers it (`TournamentClient.autoWatch`). */
    var autoWatch: Boolean
    /** `--ez autoPlay true` with `--es tourney` (this launch): the fighter auto-casts (`TourneyMatchClient.autoPlay`). */
    var autoPlay: Boolean
    /** YOU'RE UP for a new match (once per match id, only while the page is active; `TournamentClient.onCallAlert`). */
    var onCallAlert: (() -> Unit)?

    /** The tournament page came or went: the match client connects only while it shows. */
    fun setScreenActive(active: Boolean)
    /**
     * The app went to the background (false) or came back (true): only the booth ping's idle link follows it; a match or
     * watch stays on [setScreenActive]. Empty by default, so a flavor or fake without a link needs nothing.
     */
    fun setAppVisible(visible: Boolean) {}
    fun select(tournamentId: String)
    fun register(hero: HeroCharacter)
    fun createTeam(hero: HeroCharacter, onWritten: () -> Unit = {})
    fun joinTeam(code: String, hero: HeroCharacter, onWritten: () -> Unit = {})
    fun playSolo(hero: HeroCharacter, onWritten: () -> Unit = {})
    fun leaveTeam(onWritten: () -> Unit = {})
    fun withdraw()
    fun watch()
    fun stopWatching()
    /**
     * Stops the match client's watch mode by itself: for a match client still watching while the tournament client has no
     * watching id ([stopWatching] would stop nothing then; Task 4 review ruling).
     */
    fun stopWatchingMatch()
    /** The selected hero changed (null when none is left): live entries follow it. */
    fun heroChanged(hero: HeroCharacter?)
    /** CLEAR PLAYERS, before the new player id is used anywhere: the old id's live entries are withdrawn. */
    fun clearPlayer(newPlayerId: String)
    /** `--es tourney register|create|solo|join:CODE` (this launch only). */
    fun applyLaunchSwitch(value: String?, hero: HeroCharacter?)
}

/** The TOURNAMENT page's route (also the Main screen's `MainMenu.Item.TOURNAMENT` key that opens it). */
internal const val TOURNAMENT_PAGE = "TOURNAMENT"

/** The launch rules of the tournament (Decision 8: Android twins of the Swift switches). Pure, so JVM tests reach them. */
internal object TournamentWiring {

    /**
     * The page a launch opens on. A valid `--es tourney` opens TOURNAMENT, unless a launch page (mesh, settings, prize
     * screens) was asked for or a Raid table is being joined (play in progress shows, [MainMenu.screen]); a flavor
     * without the tournament ([hasTournament] false, cppDitto) ignores it.
     */
    fun startPage(extras: LaunchExtras, tableIdle: Boolean, hasTournament: Boolean, matchActive: Boolean = false): String = when {
        // A navigation reopened while my match (or a watched one) runs (final review 1): leaving TOURNAMENT would make the
        // page gate stop the match client, and the host would see "connection lost".
        hasTournament && matchActive -> TOURNAMENT_PAGE
        extras.openMesh -> "PRESENCE"
        extras.openConfig -> "SETTINGS"
        extras.statsScreen == "codes" -> "CODES"
        extras.statsScreen == "leaderboard" -> "LEADERBOARDS"
        extras.joinCode != null || !tableIdle -> "RAID"
        hasTournament && TournamentSwitch.phone(extras.tourney) != null -> TOURNAMENT_PAGE
        else -> "MENU"
    }

    /** `--ez autoPlay true` starts Raid bot mode only without `--es arena` and `--es tourney` (then that mode auto-plays). */
    fun startsRaidBot(extras: LaunchExtras): Boolean = extras.autoPlay && extras.arena == null && extras.tourney == null

    /**
     * Every launch (switches are this launch's only): WATCH by itself with `--ez tourneyWatch true`, the match auto-casts
     * with `--ez autoPlay true --es tourney …`, and `--es tourney` reaches the client with the hero `--es hero` selected.
     */
    fun applyLaunch(extras: LaunchExtras, tournament: CocosTournament, hero: HeroCharacter?) {
        tournament.autoWatch = extras.tourneyWatch
        tournament.autoPlay = extras.autoPlay && extras.tourney != null
        extras.tourney?.let { tournament.applyLaunchSwitch(it, hero) }
    }

    /**
     * The page is rebuilt when the activity resumes on it: the lobby's permissions line reads the grants only when the page is
     * built, and the system permission dialog (Grant Bluetooth & nearby Wi-Fi) pauses and resumes the activity.
     */
    fun rebuildOnResume(page: String): Boolean = page == TOURNAMENT_PAGE

    /** `PlayerNavigation.setVisible(true)`: [publish] the page again when [rebuildOnResume] holds and the navigation is [open]. */
    fun resumed(page: String, open: Boolean, publish: () -> Unit) {
        if (open && rebuildOnResume(page)) publish()
    }

    /**
     * `PlayerNavigation.setVisible` (`MainActivity.onPause` / `onResume`): the app's visibility goes to the tournament, so
     * its idle booth link closes in the background (final review I1). The permission dialog also pauses the activity; the
     * link then drops and comes back, which is harmless.
     */
    fun visibility(visible: Boolean, tournament: CocosTournament?) {
        tournament?.setAppVisible(visible)
    }

    /** The match client runs for my match or a watched one: [startPage] keeps TOURNAMENT (its gate keeps the client active). */
    fun matchActive(match: TourneyMatchView): Boolean = match.running || match.watching
}

/**
 * The tournament page's presence: `setScreenActive` once on enter and once on leave, and the call alert plays only while
 * the page shows (the client alerts only while active; this is the app's half of Decision 6). The hero book and System
 * Configuration opened from the tournament count as the tournament: Compose drew them over its screen, which stayed active.
 */
internal class TournamentPageGate(val tournament: CocosTournament, private val playAlert: () -> Unit) {
    var showing = false
        private set

    init {
        tournament.onCallAlert = { if (showing) playAlert() }
    }

    /** [page] now shows; [under]: the page it returns to (the hero book's lobby, the settings' page), when it has one. */
    fun pageShown(page: String, under: String? = null) {
        val now = page == TOURNAMENT_PAGE || (page in OVERLAYS && under == TOURNAMENT_PAGE)
        if (now == showing) return
        showing = now
        tournament.setScreenActive(now)
    }

    private companion object {
        /** Pages drawn over the tournament in Compose (the hero book, System Configuration). */
        val OVERLAYS = setOf("HERO", "SETTINGS")
    }
}

/**
 * Back on the TOURNAMENT page, the system gesture and the header arrow alike (Decision 5; the retired Compose
 * `MainActivity` and Swift's player): while watching it stops watching and the ladder shows (never blocked); during my
 * countdown or live duel it is blocked ([MainMenu.canGoBack]'s `inTourneyDuel`: going back would stop the match); otherwise
 * the page is left (the page gate then deactivates the match client).
 */
internal object CocosTournamentBack {
    enum class Result { STOPPED_WATCHING, BLOCKED, LEAVE }

    fun press(tournament: CocosTournament): Result {
        val match = tournament.match.value
        val state = tournament.state.value
        if (CocosTournamentScreen.watching(state, match)) {
            stopWatching(tournament)
            return Result.STOPPED_WATCHING
        }
        val canGoBack = MainMenu.canGoBack(MainMenu.Screen.TOURNAMENT, seated = false, inMatch = false,
            inTourneyDuel = match.onDuelScreen)
        return if (canGoBack) Result.LEAVE else Result.BLOCKED
    }

    /**
     * Stops watching: Back's rule, and STOP WATCHING's (the ladder's button and the duel's footer, Task 6 fold-in 8). When
     * the match client watches but the tournament client has no watching id, the match client itself is stopped, so nothing
     * is left watching.
     */
    fun stopWatching(tournament: CocosTournament) {
        val match = tournament.match.value
        val state = tournament.state.value
        tournament.stopWatching()
        if (match.watching && !state.watching) tournament.stopWatchingMatch()
    }

    /** What `PlayerNavigation.back()` does on [page]: publish and stay (stopped watching), stay (blocked), or the usual Back. */
    enum class Nav { PUBLISH_AND_STAY, STAY, LEAVE }

    fun navigate(page: String, tournament: CocosTournament?): Nav {
        if (page != TOURNAMENT_PAGE || tournament == null) return Nav.LEAVE
        return when (press(tournament)) {
            Result.STOPPED_WATCHING -> Nav.PUBLISH_AND_STAY
            Result.BLOCKED -> Nav.STAY
            Result.LEAVE -> Nav.LEAVE
        }
    }
}

/**
 * CLEAR PLAYERS' player-id order: the roster writes a fresh id ([CharacterRoster.removeAll], [PlayerReset]); the
 * tournament withdraws the old id's live entries and takes the new id; only then the table uses it ([resetTable],
 * `TableClient.resetPlayer`). The retired Compose app did the same from `onClear`.
 */
internal object CocosClearPlayers {
    fun run(roster: CharacterRoster, store: KeyValueStore, tournament: CocosTournament?, resetTable: () -> Unit) {
        roster.removeAll()
        store.getString(PlayerReset.PLAYER_ID_KEY)?.let { tournament?.clearPlayer(it) }
        resetTable()
    }
}

/**
 * The Main screen's buttons: the shared [MainMenu.Item] list. TOURNAMENT only where the tournament clients exist
 * (kotlinDitto); the cppDitto flavor has none.
 */
internal fun cocosMenuItems(hasTournament: Boolean): List<MainMenu.Item> =
    if (hasTournament) MainMenu.Item.entries else MainMenu.Item.entries.filter { it != MainMenu.Item.TOURNAMENT }
