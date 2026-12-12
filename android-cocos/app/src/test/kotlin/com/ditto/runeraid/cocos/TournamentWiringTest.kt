package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DuelUi
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.KeyValueStore
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.PlayerReset
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyMatchView
import com.ditto.runeraid.tournament.Registration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Task 2: the tournament clients wired into the Cocos player, through the [CocosTournament] seam (fakes, no Ditto). */
class TournamentWiringTest {
    private class MemoryStore : KeyValueStore {
        val map = mutableMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
        override fun remove(keys: Collection<String>) { keys.forEach(map::remove) }
    }

    private val ada = HeroCharacter(name = "Ada", classId = "mage", portraitId = 3)

    @Test fun tourneyExtraOpensTheTournamentPage() {
        val launch = LaunchExtras(tourney = "register")
        assertEquals(TOURNAMENT_PAGE, TournamentWiring.startPage(launch, tableIdle = true, hasTournament = true))
        // Not a phone value, or a flavor with no tournament (cppDitto): the Main screen as before.
        assertEquals("MENU", TournamentWiring.startPage(LaunchExtras(tourney = "bogus"), tableIdle = true, hasTournament = true))
        assertEquals("MENU", TournamentWiring.startPage(launch, tableIdle = true, hasTournament = false))
        // A table being joined still wins (MainMenu.screen: play in progress shows).
        assertEquals("RAID", TournamentWiring.startPage(launch.copy(joinCode = "ABCD"), tableIdle = true, hasTournament = true))
        // The other launch pages keep their place.
        assertEquals("SETTINGS", TournamentWiring.startPage(launch.copy(openConfig = true), tableIdle = true, hasTournament = true))
        // The switch reaches the client with the hero selected by `--es hero` (applied before navigation opens).
        val fake = FakeTournament()
        TournamentWiring.applyLaunch(launch, fake, ada)
        assertEquals(listOf("launch:register:Ada"), fake.calls)
        // join:CODE goes through as typed; the client's TournamentSwitch reads it.
        val joiner = FakeTournament()
        TournamentWiring.applyLaunch(LaunchExtras(tourney = "join:abcd"), joiner, ada)
        assertEquals(listOf("launch:join:abcd:Ada"), joiner.calls)
        // tourneyWatch is this launch's only: set from every launch, off when absent.
        val watcher = FakeTournament()
        TournamentWiring.applyLaunch(LaunchExtras(tourneyWatch = true), watcher, ada)
        assertTrue(watcher.autoWatch)
        assertTrue(watcher.calls.isEmpty())
        TournamentWiring.applyLaunch(LaunchExtras(), watcher, ada)
        assertFalse(watcher.autoWatch)
    }

    @Test fun autoPlayWithTourneyNeverStartsRaidBots() {
        val both = LaunchExtras(autoPlay = true, hasAutoPlay = true, tourney = "register")
        assertFalse(TournamentWiring.startsRaidBot(both))
        val fake = FakeTournament()
        TournamentWiring.applyLaunch(both, fake, ada)
        assertTrue(fake.autoPlay, "the tournament match casts by itself")
        // Without --es tourney: Raid bot mode as before, and the match never auto-casts.
        val raid = LaunchExtras(autoPlay = true, hasAutoPlay = true)
        assertTrue(TournamentWiring.startsRaidBot(raid))
        TournamentWiring.applyLaunch(raid, fake, ada)
        assertFalse(fake.autoPlay)
        // The Arena keeps its own auto-play; no Raid bot either.
        assertFalse(TournamentWiring.startsRaidBot(LaunchExtras(autoPlay = true, arena = "join")))
    }

    @Test fun callAlertOnlyWhileTheTournamentPageShows() {
        val fake = FakeTournament()
        var alerts = 0
        val gate = TournamentPageGate(fake) { alerts++ }
        gate.pageShown("MENU")
        fake.onCallAlert?.invoke()
        assertEquals(0, alerts)
        assertTrue(fake.calls.isEmpty(), "never active before the page shows")
        gate.pageShown(TOURNAMENT_PAGE)
        gate.pageShown(TOURNAMENT_PAGE)
        assertEquals(listOf("screen:true"), fake.calls, "once on enter")
        fake.onCallAlert?.invoke()
        assertEquals(1, alerts)
        gate.pageShown("MENU")
        assertEquals(listOf("screen:true", "screen:false"), fake.calls, "once on leave")
        fake.onCallAlert?.invoke()
        assertEquals(1, alerts)
        // The Settings sheet over another page, or the hero book from another lobby, is not the tournament page either.
        gate.pageShown("SETTINGS", under = "RAID")
        gate.pageShown("HERO", under = "ARENA")
        fake.onCallAlert?.invoke()
        assertEquals(1, alerts)
        assertEquals(listOf("screen:true", "screen:false"), fake.calls)
    }

    /** Compose drew the hero book and System Configuration over the tournament screen, so its client stayed active. */
    @Test fun heroBookAndSettingsOverTheTournamentKeepItActive() {
        val fake = FakeTournament()
        var alerts = 0
        val gate = TournamentPageGate(fake) { alerts++ }
        gate.pageShown(TOURNAMENT_PAGE)
        gate.pageShown("HERO", under = TOURNAMENT_PAGE)
        gate.pageShown("SETTINGS", under = TOURNAMENT_PAGE)
        fake.onCallAlert?.invoke()
        assertEquals(1, alerts, "YOU'RE UP still plays over the book or the settings")
        gate.pageShown(TOURNAMENT_PAGE)
        assertEquals(listOf("screen:true"), fake.calls, "never stopped while the book or settings showed")
        gate.pageShown("MENU")
        assertEquals(listOf("screen:true", "screen:false"), fake.calls)
    }

    @Test fun clearPlayersClearsTheTournamentPlayerFirst() {
        val store = MemoryStore()
        store.putString(PlayerReset.PLAYER_ID_KEY, "00".repeat(16))
        val roster = CharacterRoster(store)
        roster.save(ada)
        // One list for the roster, the fake and the table: the asserted order is the order the calls were made.
        val order = mutableListOf<String>()
        val fake = FakeTournament(order)
        roster.onClear = { order += "roster cleared" }
        CocosClearPlayers.run(roster, store, fake) { order += "table reset" }
        val newId = store.getString(PlayerReset.PLAYER_ID_KEY)!!
        assertNotEquals("00".repeat(16), newId)
        // The old id's entries are withdrawn (with the fresh id) before the table uses the new id.
        assertEquals(listOf("roster cleared", "clearPlayer:$newId", "table reset"), order)
        assertTrue(roster.state.value.characters.isEmpty())
        // cppDitto: no tournament, the rest still runs.
        var reset = false
        CocosClearPlayers.run(roster, store, null) { reset = true }
        assertTrue(reset)
    }

    @Test fun menuShowsTournament() {
        assertEquals(MainMenu.Item.entries, cocosMenuItems(hasTournament = true))
        assertTrue(MainMenu.Item.TOURNAMENT in cocosMenuItems(hasTournament = true))
        // The cppDitto flavor has no tournament clients: no button there.
        assertFalse(MainMenu.Item.TOURNAMENT in cocosMenuItems(hasTournament = false))
        assertEquals("TOURNAMENTS", Registration.phoneText.heading)
        assertEquals("TOURNAMENT", TOURNAMENT_PAGE)
        assertEquals(MainMenu.Item.TOURNAMENT.name, TOURNAMENT_PAGE)
    }

    /**
     * Task 9 (Pixel 10, fresh install): after "Grant Bluetooth & nearby Wi-Fi" and Allow, the lobby kept "Missing: …" because
     * nothing rebuilt the page. The system dialog pauses and resumes the activity, so the page is rebuilt on resume.
     */
    @Test fun theTournamentPageIsRebuiltOnResumeSoThePermissionsLineFollowsTheGrants() {
        assertTrue(TournamentWiring.rebuildOnResume(TOURNAMENT_PAGE))
        // Only the tournament lobby shows the permissions line.
        assertFalse(TournamentWiring.rebuildOnResume("MENU"))
        assertFalse(TournamentWiring.rebuildOnResume("RAID"))
        // The rebuilt page drops the line once nothing is missing.
        val missing = CocosTournamentScreen.page(TournamentUiState(), hasHero = true, typed = "",
            heroes = kotlinx.serialization.json.JsonArray(emptyList()), missingPermissions = listOf("BLUETOOTH_SCAN")).toString()
        val granted = CocosTournamentScreen.page(TournamentUiState(), hasHero = true, typed = "",
            heroes = kotlinx.serialization.json.JsonArray(emptyList()), missingPermissions = emptyList()).toString()
        assertTrue("\"permissions\"" in missing)
        assertFalse("\"permissions\"" in granted)
    }

    /**
     * Final review 4: `PlayerNavigation.setVisible(true)` hands its resume to [TournamentWiring.resumed], which publishes the
     * page (rebuilt) only on TOURNAMENT with the navigation open; dropping the publish there fails this test.
     */
    @Test fun resumingOnTheTournamentPagePublishesItAgain() {
        var publishes = 0
        TournamentWiring.resumed(TOURNAMENT_PAGE, open = true) { publishes++ }
        assertEquals(1, publishes, "the tournament page is published again on resume")
        TournamentWiring.resumed("MENU", open = true) { publishes++ }
        TournamentWiring.resumed(TOURNAMENT_PAGE, open = false) { publishes++ }
        assertEquals(1, publishes, "not on another page, nor before the navigation opened")
    }

    /**
     * Booth ping final review I1: `PlayerNavigation.setVisible` (onPause / onResume) hands the app's visibility to the
     * tournament through [TournamentWiring.visibility], so the idle link closes in the background; dropping the call fails.
     */
    @Test fun theAppsVisibilityGoesToTheTournament() {
        val fake = FakeTournament()
        TournamentWiring.visibility(false, fake)
        TournamentWiring.visibility(true, fake)
        assertEquals(listOf("visible:false", "visible:true"), fake.calls)
        TournamentWiring.visibility(false, null) // no tournament (cppDitto): nothing to tell
    }

    /**
     * Final review 1: a navigation reopened while my match (or a watched one) runs opens on TOURNAMENT, so the page gate never
     * stops the match client (the host would see "connection lost"), and the new navigation's duel draws the match again.
     */
    @Test fun aNavigationReopenedMidDuelStaysOnTheTournamentAndTheDuelReattaches() {
        val live = TourneyMatchView(running = true, step = TourneyMatchStep.Live)
        assertTrue(TournamentWiring.matchActive(live))
        assertTrue(TournamentWiring.matchActive(TourneyMatchView(step = TourneyMatchStep.Watching, watching = true)))
        assertFalse(TournamentWiring.matchActive(TourneyMatchView()))
        val reopen = LaunchExtras()
        assertEquals(TOURNAMENT_PAGE, TournamentWiring.startPage(reopen, tableIdle = true, hasTournament = true, matchActive = true))
        assertEquals("MENU", TournamentWiring.startPage(reopen, tableIdle = true, hasTournament = true, matchActive = false))
        // The running match wins over the other launch pages, which would stop it.
        assertEquals(TOURNAMENT_PAGE, TournamentWiring.startPage(LaunchExtras(openConfig = true), tableIdle = true,
            hasTournament = true, matchActive = true))
        assertEquals("MENU", TournamentWiring.startPage(reopen, tableIdle = true, hasTournament = false, matchActive = true))

        val source = FakeDuelSource().apply { duel.value = DuelUi(live = true, liveEndsAtMs = 90_000) }
        val fake = FakeTournament(duelSource = source).apply { mutableMatch.value = live }
        val gate = TournamentPageGate(fake) {}
        val sink = RecordingSink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            gate.pageShown(TOURNAMENT_PAGE)
            val before = CocosTournamentDuel(fake, sink, look = { CocosDuelLook("mage", 1) }, now = { 1_000L },
                context = Dispatchers.Unconfined)
            before.sync(before.shows(TOURNAMENT_PAGE, fake.state.value, fake.match.value), scope)
            val first = assertNotNull(sink.started)
            // openNavigation: the old navigation closes (its duel stops), the new one opens on startPage and publishes.
            before.stop()
            assertTrue(sink.stopped === first)
            val page = TournamentWiring.startPage(reopen, tableIdle = true, hasTournament = true,
                matchActive = TournamentWiring.matchActive(fake.match.value))
            gate.pageShown(page)
            assertEquals(listOf("screen:true"), fake.calls, "the match client is never stopped")
            val after = CocosTournamentDuel(fake, sink, look = { CocosDuelLook("mage", 1) }, now = { 1_000L },
                context = Dispatchers.Unconfined)
            assertTrue(after.shows(page, fake.state.value, fake.match.value))
            after.sync(true, scope)
            val second = assertNotNull(sink.started)
            assertTrue(second !== first, "the new navigation's duel is the live one")
            assertEquals(TOURNAMENT_PAGE, second.returnPage)
            assertTrue(sink.published.isNotEmpty())
            after.stop()
        } finally {
            scope.cancel()
        }
    }

    /**
     * Final review 2: the activity finishing ([CocosReplayBridge.closeNavigation]) on TOURNAMENT stops the match client and
     * the call alert, and a later navigation starts from a gate that says nothing shows.
     */
    @Test fun closingTheNavigationClosesTheTournamentGate() {
        val fake = FakeTournament()
        var alerts = 0
        val gate = TournamentPageGate(fake) { alerts++ }
        val saved = CocosReplayBridge.tournamentGate
        CocosReplayBridge.tournamentGate = gate
        try {
            gate.pageShown(TOURNAMENT_PAGE)
            CocosReplayBridge.closeNavigation()
            assertEquals(listOf("screen:true", "screen:false"), fake.calls)
            assertFalse(gate.showing)
            fake.onCallAlert?.invoke()
            assertEquals(0, alerts, "no YOU'RE UP with no UI")
            // A navigation opened later shows TOURNAMENT again: active once more.
            gate.pageShown(TOURNAMENT_PAGE)
            assertEquals(listOf("screen:true", "screen:false", "screen:true"), fake.calls)
        } finally {
            CocosReplayBridge.tournamentGate = saved
        }
    }

    private class RecordingSink : CocosLiveSink {
        var started: CocosArenaDriver? = null
        var stopped: CocosArenaDriver? = null
        val published = mutableListOf<CocosReplayState>()
        override fun startLive(driver: CocosArenaDriver) { started = driver }
        override fun publishLiveState(state: CocosReplayState, sourceNanos: Long, fromUpdate: Boolean) { published += state }
        override fun stopLive(driver: CocosArenaDriver) { stopped = driver }
    }

    private class CueSink : SoundSink {
        val cues = mutableListOf<String>()
        override fun settings(master: Int, music: Int, effects: Int, on: Boolean) = true
        override fun music(context: Int, wing: String?) = true
        override fun cue(id: String) { cues += id }
        override fun otherAudio(playing: Boolean) {}
        override fun log(on: Boolean) {}
    }

    @Test fun callAlertPlaysTheStingWhenSoundIsOn() {
        val sink = CueSink()
        CocosSound.sink = sink
        CocosSound.settings(com.ditto.runeraid.net.SoundSettings(on = true))
        var rings = 0
        CocosHaptics.callAlertSound { rings++ }
        assertEquals(listOf("sting.youre_up"), sink.cues)
        assertEquals(0, rings)
        CocosSound.resetForTest()
    }

    @Test fun callAlertPlaysTheRingtoneWhenSoundIsOff() {
        val sink = CueSink()
        CocosSound.sink = sink
        CocosSound.settings(com.ditto.runeraid.net.SoundSettings(on = false))
        var rings = 0
        CocosHaptics.callAlertSound { rings++ }
        assertEquals(emptyList(), sink.cues)
        assertEquals(1, rings)
        CocosSound.resetForTest()
    }

    /** Music at 0 (or the media volume at 0) silences the sting, so the call falls back to the ringtone. */
    @Test fun callAlertPlaysTheRingtoneWhenTheStingWouldBeSilent() {
        val sink = CueSink()
        CocosSound.sink = sink
        CocosSound.settings(com.ditto.runeraid.net.SoundSettings(music = 0))
        var rings = 0
        CocosHaptics.callAlertSound { rings++ }
        CocosSound.settings(com.ditto.runeraid.net.SoundSettings())
        CocosHaptics.callAlertSound(mediaAudible = false) { rings++ }
        assertEquals(emptyList(), sink.cues)
        assertEquals(2, rings)
        CocosSound.resetForTest()
    }
}
