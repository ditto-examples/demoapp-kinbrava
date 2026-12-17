package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyMatchView
import com.ditto.runeraid.net.TourneyWatchPhase
import com.ditto.runeraid.tournament.LadderMatch
import com.ditto.runeraid.tournament.LadderRound
import com.ditto.runeraid.tournament.LadderState
import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneLadder
import com.ditto.runeraid.tournament.PhoneUp
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.Side
import com.ditto.runeraid.tournament.TourneyFormat
import com.ditto.runeraid.tournament.TourneyStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Task 4: the started tournament's ladder, the YOU'RE UP / result card, the watch card, and Back on the TOURNAMENT page
 * (Decision 5). Every word is the shared [Registration.phoneText] or the client's lines; the order is Swift's
 * (TournamentLadderView, TourneyMatchCard, TourneyWatchScreen).
 */
class CocosTournamentLadderTest {
    private val x = Registration.phoneText

    private val card = LobbyItem("t1", TourneyFormat.TWO_V_TWO, title = "PVP TOURNAMENT · 2V2", place = "Table 4 · DevCon",
        line = "Started · round 1 of 2", joinable = false, mine = true, createdAtMs = 1, stage = TourneyStatus.RUNNING)

    private val r1m0 = LadderMatch("r1m0", "Vex & Mara", "Kael & Ora", Side.A, next = false, mine = true,
        line = "Vex & Mara beat Kael & Ora by forfeit")
    private val r1m1 = LadderMatch("r1m1", "Bot Ash & Bot Fen", "Lio & Nim", null, next = true, mine = false, tag = "LIVE")
    private val final = LadderMatch("r2m0", "Vex & Mara", "Winner of Bot Ash & Bot Fen / Lio & Nim", null, next = false, mine = true)

    private val ladder = PhoneLadder(
        LadderState.IN, "Your next match: the final against Winner of Bot Ash & Bot Fen / Lio & Nim, 1 match from now",
        partnerLine = "Your partner: Mara", nextLine = "Next: Bot Ash & Bot Fen against Lio & Nim",
        championLine = "Champion: Vex & Mara",
        path = listOf(r1m0, final),
        rounds = listOf(LadderRound("ROUND 1", listOf(r1m0, r1m1)), LadderRound("FINAL", listOf(final))),
        up = null, nowLine = "Now playing: Bot Ash & Bot Fen against Lio & Nim", canWatch = true,
    )

    private fun state(ladder: PhoneLadder? = this.ladder, correction: String? = null, watching: Boolean = false) =
        TournamentUiState(lobby = listOf(card), selectedId = "t1", online = true, ladder = ladder, correction = correction,
            watching = watching)

    private fun blocks(page: JsonObject) = page["blocks"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.flag(key: String) = this[key]!!.jsonPrimitive.boolean
    private fun JsonObject.num(key: String) = this[key]!!.jsonPrimitive.int
    private fun kinds(page: JsonObject) = blocks(page).map { it.str("kind") }
    private fun lines(panel: JsonObject) = panel["lines"]!!.jsonArray.map { it.jsonObject }

    @Test fun ladderJsonMatchesSwift() {
        val correction = "The booth changed your last result: Vex & Mara beat Kael & Ora."
        val page = CocosTournamentScreen.page(state(correction = correction), hasHero = true, typed = "")
        assertEquals("lobby", page.str("view"))
        // No shelf once a ladder exists (the hero is frozen into the bracket); the cards stay, then the ladder in Swift's
        // order, and no registration line or button.
        assertEquals(listOf("heading", "card", "heading", "line", "line", "line", "button", "line", "line", "champion",
            "section", "match", "match", "section", "round", "match", "match", "round", "match"), kinds(page))
        val b = blocks(page)
        assertEquals(x.heading, b[0].str("text"))
        assertEquals(x.ladder, b[2].str("text"))
        assertEquals(ladder.line, b[3].str("text"))
        assertEquals("gold", b[3].str("color"), "in: the headline is gold")
        assertEquals(correction, b[4].str("text"))
        assertEquals("warn", b[4].str("color"))
        assertTrue(b[4].flag("announce"), "the booth's correction is announced (Task 7's live region)")
        assertEquals(ladder.nowLine, b[5].str("text"))
        assertEquals("text", b[5].str("color"))
        val watch = b[6]
        assertEquals(x.watch, watch.str("text"))
        assertEquals("tourney/watch", watch.str("action"))
        assertEquals("", watch.str("icon"), "Swift's WATCH has no icon (the art isn't approved)")
        assertEquals("gold", watch.str("tint"))
        assertTrue(watch.flag("enabled"))
        assertEquals(listOf("Your partner: Mara", "Next: Bot Ash & Bot Fen against Lio & Nim"), listOf(b[7].str("text"), b[8].str("text")))
        assertEquals("Champion: Vex & Mara", b[9].str("text"))
        assertEquals("icons/tourney_champion.png", b[9].str("icon"))
        assertEquals(x.yourPath, b[10].str("text"))
        assertEquals("", b[10].str("icon"))
        // YOUR PATH: framed rows with their round; the winner marked, the forfeit line under it.
        val first = b[11]
        assertEquals("ROUND 1", first.str("round"))
        assertEquals("Vex & Mara", first.str("a"))
        assertEquals("Kael & Ora", first.str("b"))
        assertEquals("a", first.str("winner"))
        assertEquals(x.against, first.str("against"))
        assertEquals("Vex & Mara beat Kael & Ora by forfeit", first.str("line"))
        assertTrue(first.flag("framed"))
        assertFalse(first.flag("next"))
        assertEquals("ROUND 1, Vex & Mara, won against Kael & Ora, Vex & Mara beat Kael & Ora by forfeit", first.str("spoken"))
        assertEquals("FINAL", b[12].str("round"))
        assertEquals("", b[12].str("winner"))
        assertEquals("", b[12].str("line"))
        // ALL MATCHES with the ladder icon; each round's title, then unframed rows with no round in the line.
        assertEquals(x.allMatches, b[13].str("text"))
        assertEquals("icons/tourney_ladder.png", b[13].str("icon"))
        assertEquals("ROUND 1", b[14].str("text"))
        val upNext = b[16]
        assertFalse(upNext.flag("framed"))
        assertEquals("", upNext.str("round"))
        assertTrue(upNext.flag("next"))
        assertEquals(x.upNext, upNext.str("upNext"))
        assertEquals("Up next, Bot Ash & Bot Fen against Lio & Nim", upNext.str("spoken"))
        assertEquals("FINAL", b[17].str("text"))

        // Out, no partner, nothing to watch, no correction: the headline is plain and only what is there shows.
        val out = ladder.copy(state = LadderState.OUT, line = "Your team is out in round 1. Thanks for playing!", partnerLine = null,
            nowLine = null, canWatch = false, championLine = null, path = listOf(r1m0))
        val outPage = CocosTournamentScreen.page(state(out), true, "")
        assertEquals(listOf("heading", "card", "heading", "line", "line", "section", "match", "section", "round", "match", "match",
            "round", "match"), kinds(outPage))
        assertEquals("text", blocks(outPage)[3].str("color"))
        // Not in the tournament: no YOUR PATH.
        val notIn = out.copy(state = LadderState.NOT_IN, line = "This tournament has started. Follow the ladder below.", path = emptyList())
        val notInPage = CocosTournamentScreen.page(state(notIn), true, "")
        assertEquals(listOf(x.allMatches), blocks(notInPage).filter { it.str("kind") == "section" }.map { it.str("text") })
        // A started tournament whose bracket can't be read: the card's line is all there is.
        assertEquals(listOf("shelf", "heading", "card"), kinds(CocosTournamentScreen.page(state(ladder = null), true, "")))
        // WATCH reaches the client.
        val fake = FakeTournament()
        fake.mutableState.value = state()
        assertTrue(CocosTournamentLobby(fake).act(CocosTournamentScreen.WATCH, null))
        assertEquals(listOf("watch"), fake.calls)
    }

    @Test fun matchCardLines() {
        val up = PhoneUp("r2m0", live = false, line = "Your match against Lio & Nim is next. Stay close to the booth.")
        val called = state(ladder.copy(up = up))
        fun card(match: TourneyMatchView, s: TournamentUiState = called): JsonObject {
            val page = CocosTournamentScreen.page(s, true, "", match = match)
            assertEquals("lobby", page.str("view"))
            return blocks(page).first().also { assertEquals("panel", it.str("kind")) }
        }
        // YOU'RE UP above the ladder (no shelf while my match runs): the icon and title, the up line, connecting.
        val connecting = card(TourneyMatchView(running = true, step = TourneyMatchStep.Connecting))
        assertEquals("tourney-match", connecting.str("id"))
        assertTrue(connecting.flag("outline"))
        assertEquals(x.youreUp, connecting.str("title"))
        assertEquals("icons/tourney_1v1.png", connecting.str("icon"))
        assertEquals(26, connecting.num("titleSize"))
        assertEquals(listOf(up.line, x.connecting), lines(connecting).map { it.str("text") })
        assertEquals(listOf("text", "muted"), lines(connecting).map { it.str("color") })
        assertEquals(listOf(true, false), lines(connecting).map { it.flag("bold") })
        assertEquals("${x.youreUp}, ${up.line}, ${x.connecting}", connecting.str("spoken"))
        assertEquals(listOf("panel", "heading", "card", "heading"),
            kinds(CocosTournamentScreen.page(called, true, "", match = TourneyMatchView(running = true))).take(4))
        // Ready: the green line.
        val ready = card(TourneyMatchView(running = true, step = TourneyMatchStep.Ready))
        assertEquals(x.readyWait, lines(ready).last().str("text"))
        assertEquals("ok", lines(ready).last().str("color"))
        // No up line (not in the ladder yet): only the connection line.
        assertEquals(listOf(x.connecting), lines(card(TourneyMatchView(running = true), state(ladder.copy(up = null)))).map { it.str("text") })
        // The result for about 4 s (the client keeps it running that long): won gold, lost orange, at 26.
        val won = card(TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = true), resultLine = x.youWon))
        assertEquals("", won.str("title"))
        assertEquals(listOf(x.youWon), lines(won).map { it.str("text") })
        assertEquals("gold", lines(won).single().str("color"))
        assertEquals(26, lines(won).single().num("size"))
        val lost = card(TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = false)))
        assertEquals(x.youLost, lines(lost).single().str("text"), "no line from the client: the shared words")
        assertEquals("warn", lines(lost).single().str("color"))
        // A forfeit names the opponent (a team in 2v2) in a sentence, so it wraps at 22.
        val forfeit = "You win: Lio & Nim forfeited."
        val byForfeit = card(TourneyMatchView(running = true, step = TourneyMatchStep.Finished(true, forfeit = true), resultLine = forfeit))
        assertEquals(forfeit, lines(byForfeit).single().str("text"))
        assertEquals(22, lines(byForfeit).single().num("size"))
        val lostForfeit = "This match went to Lio & Nim by forfeit."
        assertEquals("warn", lines(card(TourneyMatchView(running = true, step = TourneyMatchStep.Finished(false, true),
            resultLine = lostForfeit))).single().str("color"))
        // A tie: the replay line.
        val replay = card(TourneyMatchView(running = true, step = TourneyMatchStep.Replay))
        assertEquals(listOf(x.replayed), lines(replay).map { it.str("text") })
        assertEquals(20, lines(replay).single().num("size"))
        // The booth changed my last result: the card shows the client's line, the ladder the correction under its headline.
        val changed = "The booth changed your last result: Lio & Nim beat Vex & Mara."
        val corrected = CocosTournamentScreen.page(state(correction = changed), true, "",
            match = TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = false), resultLine = x.youLost))
        assertEquals(x.youLost, lines(blocks(corrected).first()).single().str("text"))
        assertTrue(blocks(corrected).any { it.str("kind") == "line" && it.str("text") == changed })
        // Not running: no card. Offline: no card (the words arrive with Ditto).
        assertFalse("panel" in kinds(CocosTournamentScreen.page(called, true, "")))
        assertFalse("panel" in kinds(CocosTournamentScreen.page(called.copy(online = false), true, "", match = TourneyMatchView(running = true))))
        // My countdown or live duel: the duel view (Task 5 draws the duel), no way back from the header.
        val duel = CocosTournamentScreen.page(called, true, "", match = TourneyMatchView(running = true, step = TourneyMatchStep.Live))
        assertEquals("duel", duel.str("view"))
        assertFalse(duel["back"]!!.jsonObject.flag("shown"))
        // Task 5: the duel itself draws there (CocosTournamentDuel), so the page has no fallback card under it.
        assertTrue(blocks(duel).isEmpty(), "no YOU'RE UP card reading \"Connecting to the host…\" during the duel")
        val lobbyBack = CocosTournamentScreen.page(called, true, "", match = TourneyMatchView(running = true))["back"]!!.jsonObject
        assertTrue(lobbyBack.flag("shown"))
        // The standard back button (2026-12-17): "‹ MENU", "Back to the menu".
        assertEquals("MENU", lobbyBack.str("word"))
        assertEquals("Back to the menu", lobbyBack.str("spoken"))
    }

    @Test fun watchCardStates() {
        val watching = state(watching = true)
        fun page(match: TourneyMatchView, row: String? = null, s: TournamentUiState = watching) =
            CocosTournamentScreen.page(s, true, "", match = match, watchRow = row)
        fun card(page: JsonObject): JsonObject {
            assertEquals("watch", page.str("view"))
            assertEquals(listOf("panel", "button"), kinds(page), "one card, then STOP WATCHING; no shelf, cards or ladder")
            return blocks(page).first()
        }
        fun stop(page: JsonObject) = blocks(page).last()
        // Connecting (just pressed WATCH).
        val connecting = page(TourneyMatchView(running = true, watching = true))
        val c = card(connecting)
        assertEquals("tourney-watch", c.str("id"))
        assertFalse(c.flag("outline"))
        assertEquals(x.watch, c.str("title"))
        assertEquals(16, c.num("titleSize"))
        assertEquals("", c.str("icon"))
        assertEquals(listOf(x.connecting, ladder.nowLine), lines(c).map { it.str("text") })
        assertEquals(listOf("muted", "text"), lines(c).map { it.str("color") })
        assertEquals(listOf(true, false), lines(c).map { it.flag("bold") })
        assertEquals(x.stopWatching, stop(connecting).str("text"))
        assertEquals("tourney/stopWatching", stop(connecting).str("action"))
        assertEquals("warn", stop(connecting).str("tint"))
        assertEquals("", stop(connecting).str("icon"))
        assertTrue(stop(connecting).flag("enabled"))
        // The header's back button stops watching: shown, "‹ TOURNAMENT", and spoken so (2026-12-17).
        assertTrue(connecting["back"]!!.jsonObject.flag("shown"))
        assertEquals("TOURNAMENT", connecting["back"]!!.jsonObject.str("word"))
        // TalkBack names what Back does and the word it shows (fix round 1).
        assertEquals("${x.stopWatchingLabel}, back to the tournament", connecting["back"]!!.jsonObject.str("spoken"))
        // Full (the client says hello again every 15 s): the orange full line.
        val full = card(page(TourneyMatchView(running = true, step = TourneyMatchStep.WatchFull, watching = true)))
        assertEquals(x.watchFull, lines(full).first().str("text"))
        assertEquals("warn", lines(full).first().str("color"))
        // A called match: "Watching: {a} against {b}" (the duel's row); without it, the waiting line.
        val row = "Watching: Bot Ash & Bot Fen against Lio & Nim"
        val calledMatch = TourneyMatchView(running = true, step = TourneyMatchStep.Watching, watching = true,
            watchPhase = TourneyWatchPhase.Called)
        assertEquals(row, lines(card(page(calledMatch, row))).first().str("text"))
        assertEquals("text", lines(card(page(calledMatch, row))).first().str("color"))
        assertEquals(x.watchWaiting, lines(card(page(calledMatch, null))).first().str("text"))
        // Between matches: the waiting line, and no Now playing when nothing is live.
        val waiting = card(page(calledMatch.copy(watchPhase = TourneyWatchPhase.Waiting), row, watching.copy(ladder = ladder.copy(nowLine = null))))
        assertEquals(listOf(x.watchWaiting), lines(waiting).map { it.str("text") })
        // Countdown to the result: the duel shows (Task 5), STOP WATCHING under it.
        val live = page(calledMatch.copy(watchPhase = TourneyWatchPhase.Live), row)
        assertEquals("watch", live.str("view"))
        assertTrue(live.flag("duel"))
        assertFalse(page(calledMatch, row).flag("duel"))
        // The client's own flag alone (WATCH pressed, the match client not started yet) is watching too.
        assertEquals("watch", page(TourneyMatchView(), s = watching).str("view"))
        assertEquals("lobby", page(TourneyMatchView(), s = watching.copy(watching = false)).str("view"))
        // STOP WATCHING reaches the client.
        val fake = FakeTournament()
        fake.mutableState.value = watching
        assertTrue(CocosTournamentLobby(fake).act(CocosTournamentScreen.STOP_WATCHING, null))
        assertEquals(listOf("stopWatching"), fake.calls)
        assertNull(c["announce"])
    }

    @Test fun backWhileWatchingStopsWatching() {
        val fake = FakeTournament()
        // Watching (either flag): Back stops watching and stays on the TOURNAMENT page (the ladder shows); never blocked.
        fake.mutableState.value = state(watching = true)
        assertEquals(CocosTournamentBack.Result.STOPPED_WATCHING, CocosTournamentBack.press(fake))
        fake.mutableState.value = state(watching = false)
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Watching, watching = true,
            watchPhase = TourneyWatchPhase.Live)
        assertEquals(CocosTournamentBack.Result.STOPPED_WATCHING, CocosTournamentBack.press(fake))
        // Task 4 review ruling: the match client watches but the tournament has no watching id, so stopWatching() alone
        // would stop nothing; the match client is stopped too, so Back never says STOPPED_WATCHING while nothing stops.
        assertEquals(listOf("stopWatching", "stopWatching", "stopWatchingMatch"), fake.calls)
        // On the ladder (or a result): Back leaves the page.
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = true))
        assertEquals(CocosTournamentBack.Result.LEAVE, CocosTournamentBack.press(fake))
        fake.mutableMatch.value = TourneyMatchView()
        assertEquals(CocosTournamentBack.Result.LEAVE, CocosTournamentBack.press(fake))
        assertEquals(3, fake.calls.size, "leaving calls nothing on the client (the page gate deactivates it)")
    }

    /** Fold-in 8: STOP WATCHING (the ladder's and the duel's footer, `tourney/stopWatching`) stops exactly as Back does. */
    @Test fun stopWatchingButtonFollowsTheBackRule() {
        val fake = FakeTournament()
        val lobby = CocosTournamentLobby(fake)
        // The match client watches but the tournament has no watching id: the match client is stopped too.
        fake.mutableState.value = state(watching = false)
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Watching, watching = true,
            watchPhase = TourneyWatchPhase.Live)
        assertTrue(lobby.act(CocosTournamentScreen.STOP_WATCHING, null))
        assertEquals(listOf("stopWatching", "stopWatchingMatch"), fake.calls)
        // Watching by the tournament's id: stopWatching() alone, as Back.
        fake.calls.clear()
        fake.mutableState.value = state(watching = true)
        fake.mutableMatch.value = TourneyMatchView()
        assertTrue(lobby.act(CocosTournamentScreen.STOP_WATCHING, null))
        assertEquals(listOf("stopWatching"), fake.calls)
    }

    @Test fun backDuringMyDuelIsBlocked() {
        val fake = FakeTournament()
        fake.mutableState.value = state()
        // My countdown or live duel: blocked (MainMenu.canGoBack's inTourneyDuel), nothing called.
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Countdown(3))
        assertEquals(CocosTournamentBack.Result.BLOCKED, CocosTournamentBack.press(fake))
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Live)
        assertEquals(CocosTournamentBack.Result.BLOCKED, CocosTournamentBack.press(fake))
        assertTrue(fake.calls.isEmpty())
        // Only called or ready: Back works (the match isn't on yet).
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Ready)
        assertEquals(CocosTournamentBack.Result.LEAVE, CocosTournamentBack.press(fake))
        // A live step of a stopped client is no duel.
        fake.mutableMatch.value = TourneyMatchView(running = false, step = TourneyMatchStep.Live)
        assertEquals(CocosTournamentBack.Result.LEAVE, CocosTournamentBack.press(fake))
    }

    /** Task 4 review ruling: PlayerNavigation.back()'s tournament branch (CocosTournamentBack.navigate). */
    @Test fun navigationBackOnTheTournamentPage() {
        val fake = FakeTournament()
        fake.mutableState.value = state(watching = true)
        // Watching: publish and stay on the TOURNAMENT page.
        assertEquals(CocosTournamentBack.Nav.PUBLISH_AND_STAY, CocosTournamentBack.navigate(TOURNAMENT_PAGE, fake))
        assertEquals(listOf("stopWatching"), fake.calls)
        // My live duel: stay, nothing published.
        fake.mutableState.value = state()
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Live)
        assertEquals(CocosTournamentBack.Nav.STAY, CocosTournamentBack.navigate(TOURNAMENT_PAGE, fake))
        // The ladder or a result: leave (the usual Back to MENU).
        fake.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = false))
        assertEquals(CocosTournamentBack.Nav.LEAVE, CocosTournamentBack.navigate(TOURNAMENT_PAGE, fake))
        // Other pages, or no tournament (cppDitto): the usual Back, and the tournament is never asked.
        fake.mutableState.value = state(watching = true)
        assertEquals(CocosTournamentBack.Nav.LEAVE, CocosTournamentBack.navigate("ARENA", fake))
        assertEquals(CocosTournamentBack.Nav.LEAVE, CocosTournamentBack.navigate(TOURNAMENT_PAGE, null))
        assertEquals(listOf("stopWatching"), fake.calls)
    }
}
