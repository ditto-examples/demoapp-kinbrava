package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.tournament.EntryState
import com.ditto.runeraid.tournament.LobbyItem
import com.ditto.runeraid.tournament.PhoneStatus
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamState
import com.ditto.runeraid.tournament.TourneyFormat
import com.ditto.runeraid.tournament.TourneyStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Task 3: the tournament lobby page's JSON (every word from the shared rule) and its taps, against a fake client. */
class CocosTournamentScreenTest {
    private val x = Registration.phoneText
    private val ada = HeroCharacter(name = "Ada", classId = "mage", portraitId = 3)

    private fun item(id: String, format: TourneyFormat, joinable: Boolean = true, stage: TourneyStatus = TourneyStatus.REGISTRATION,
                     line: String = "5 registered · 3 more fill a bracket of 8") =
        LobbyItem(id, format, title = "PVP TOURNAMENT · ${if (format == TourneyFormat.ONE_V_ONE) "1V1" else "2V2"}",
            place = "Table 4 · DevCon", line = line, joinable = joinable, mine = false, createdAtMs = 1, stage = stage)

    private fun status(state: EntryState, line: String, teamState: TeamState = TeamState.NONE, teamLine: String? = null,
                       code: String = "", register: Boolean = false, withdraw: Boolean = false, leave: Boolean = false,
                       pick: Boolean = false, solo: Boolean = false, create: Boolean = false) =
        PhoneStatus(state, teamState, line, teamLine, code, register, withdraw, leave, pick, solo, create)

    private fun state(item: LobbyItem, status: PhoneStatus?, writing: Boolean = false, notice: String? = null) =
        TournamentUiState(lobby = listOf(item), selectedId = item.tournamentId, status = status, online = true, writing = writing,
            notice = notice)

    private fun blocks(page: JsonObject) = page["blocks"]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.str(key: String) = this[key]!!.jsonPrimitive.content
    private fun JsonObject.flag(key: String) = this[key]!!.jsonPrimitive.boolean
    private fun kinds(page: JsonObject) = blocks(page).map { it.str("kind") }
    private fun buttons(page: JsonObject) = blocks(page).filter { it.str("kind") == "button" }
    private fun button(page: JsonObject, text: String) = buttons(page).singleOrNull { it.str("text") == text }

    @Test fun lobbyJsonFor1v1RegisterAndWithdraw() {
        val one = item("t1", TourneyFormat.ONE_V_ONE)
        val open = status(EntryState.NOT_REGISTERED, "Not registered yet.", register = true)
        val page = CocosTournamentScreen.page(state(one, open), hasHero = true, typed = "")
        assertEquals(listOf("shelf", "heading", "card", "line", "button"), kinds(page))
        val heading = blocks(page)[1]
        assertEquals(x.heading, heading.str("text"))
        val card = blocks(page)[2]
        assertEquals(one.title, card.str("title"))
        assertEquals(one.place, card.str("place"))
        assertEquals(one.line, card.str("line"), "the fill line is on the card")
        assertEquals("tourney/select/t1", card.str("action"))
        assertTrue(card.flag("selected"))
        assertTrue(card.flag("enabled"))
        assertFalse(card.flag("greyed"))
        val line = blocks(page)[3]
        assertEquals("Not registered yet.", line.str("text"))
        assertEquals("text", line.str("color"))
        val register = button(page, x.registerTitle)!!
        assertEquals("tourney/register", register.str("action"))
        assertEquals("icons/tourney_register.png", register.str("icon"))
        assertEquals("gold", register.str("tint"))
        assertTrue(register.flag("enabled"))
        assertNull(button(page, x.withdrawTitle))
        // No hero, or a write in flight: REGISTER greyed.
        assertFalse(button(CocosTournamentScreen.page(state(one, open), hasHero = false, typed = ""), x.registerTitle)!!.flag("enabled"))
        assertFalse(button(CocosTournamentScreen.page(state(one, open, writing = true), true, ""), x.registerTitle)!!.flag("enabled"))
        // Registered: WITHDRAW in orange, the status line green, the notice orange above the button.
        val inIt = status(EntryState.REGISTERED, "You're in! 5 registered.", withdraw = true)
        val registered = CocosTournamentScreen.page(state(one, inIt, notice = "Could not save your entry. Try again."), true, "")
        assertEquals(listOf("shelf", "heading", "card", "line", "line", "button"), kinds(registered))
        assertEquals("ok", blocks(registered)[3].str("color"))
        assertEquals("warn", blocks(registered)[4].str("color"))
        assertEquals("caption", blocks(registered)[4].str("style"))
        val withdraw = button(registered, x.withdrawTitle)!!
        assertEquals("tourney/withdraw", withdraw.str("action"))
        assertEquals("icons/tourney_withdraw.png", withdraw.str("icon"))
        assertEquals("warn", withdraw.str("tint"))
        assertNull(button(registered, x.registerTitle))
        // No tournament open, and offline (the words arrive once Ditto has started).
        val empty = CocosTournamentScreen.page(TournamentUiState(online = true), true, "")
        assertEquals(listOf("shelf", "heading", "empty"), kinds(empty))
        assertEquals(x.empty, blocks(empty)[2].str("text"))
        assertEquals(listOf("shelf"), kinds(CocosTournamentScreen.page(TournamentUiState(), true, "")))
        // The permissions line is last, while something is missing.
        val missing = CocosTournamentScreen.page(TournamentUiState(online = true), true, "",
            missingPermissions = listOf("android.permission.BLUETOOTH_SCAN", "android.permission.NEARBY_WIFI_DEVICES"))
        val permissions = blocks(missing).last()
        assertEquals("permissions", permissions.str("kind"))
        assertEquals("Missing: BLUETOOTH_SCAN, NEARBY_WIFI_DEVICES", permissions.str("text"))
        assertEquals("permissions", permissions.str("action"))
        // The taps reach the client with the selected hero.
        val fake = FakeTournament()
        fake.mutableState.value = state(one, open)
        val lobby = CocosTournamentLobby(fake)
        assertTrue(lobby.act("tourney/register", ada))
        assertTrue(lobby.act("tourney/withdraw", ada))
        assertTrue(lobby.act("tourney/select/t1", ada))
        assertTrue(lobby.act("tourney/register", null), "no hero: handled, nothing written")
        assertFalse(lobby.act("create", ada), "not a tournament key (the Arena's CREATE)")
        assertEquals(listOf("register:Ada", "withdraw", "select:t1"), fake.calls)
    }

    @Test fun lobbyJsonFor2v2TeamStates() {
        val two = item("t2", TourneyFormat.TWO_V_TWO)
        // Before registering: CREATE, the TEAM CODE field, JOIN (needs something typed), PLAY SOLO.
        val fresh = status(EntryState.NOT_REGISTERED, "Not registered yet.", pick = true, solo = true, create = true)
        val before = CocosTournamentScreen.page(state(two, fresh), hasHero = true, typed = "")
        assertEquals(listOf("shelf", "heading", "card", "line", "button", "field", "button", "button"), kinds(before))
        assertEquals(listOf(x.createTeamTitle, x.joinTeamTitle, x.playSoloTitle), buttons(before).map { it.str("text") })
        assertEquals(listOf("tourney/create", "tourney/join", "tourney/solo"), buttons(before).map { it.str("action") })
        assertEquals(listOf("icons/tourney_team_create.png", "icons/tourney_team_join.png", "icons/tourney_solo.png"),
            buttons(before).map { it.str("icon") })
        assertEquals(listOf(true, false, true), buttons(before).map { it.flag("enabled") })
        val field = blocks(before).single { it.str("kind") == "field" }
        assertEquals("", field.str("text"))
        assertEquals(x.codeLabel, field.str("placeholder"))
        assertEquals(x.codeAccessibility, field.str("label"))
        assertEquals("tourney/code", field.str("action"))
        assertTrue(field.flag("enabled"))
        assertTrue(button(CocosTournamentScreen.page(state(two, fresh), true, "KH"), x.joinTeamTitle)!!.flag("enabled"))
        // No hero: every choice greyed, the field too (the rule's withHero line says why).
        val noHero = CocosTournamentScreen.page(state(two, Registration.withHero(fresh, false)), hasHero = false, typed = "KH")
        assertEquals(listOf(false, false, false), buttons(noHero).map { it.flag("enabled") })
        assertFalse(blocks(noHero).single { it.str("kind") == "field" }.flag("enabled"))

        // Solo: the team line, CREATE / field / JOIN, PLAY SOLO greyed (already solo), WITHDRAW.
        val solo = status(EntryState.REGISTERED, "You're in! 6 registered.", TeamState.SOLO, "Solo: the host pairs you at the start.",
            withdraw = true, pick = true, create = true)
        val soloPage = CocosTournamentScreen.page(state(two, solo), true, "")
        assertEquals(listOf("shelf", "heading", "card", "line", "line", "button", "field", "button", "button", "button"), kinds(soloPage))
        assertEquals("text", blocks(soloPage)[4].str("color"))
        assertEquals(listOf(x.createTeamTitle, x.joinTeamTitle, x.playSoloTitle, x.withdrawTitle), buttons(soloPage).map { it.str("text") })
        assertFalse(button(soloPage, x.playSoloTitle)!!.flag("enabled"))
        assertEquals("warn", button(soloPage, x.withdrawTitle)!!.str("tint"))

        // Waiting with a code: the code (monospace, spelled out) with "Give this code to your partner"; CREATE greyed.
        val waiting = status(EntryState.REGISTERED, "You're in! 6 registered.", TeamState.WAITING_FOR_PARTNER,
            "Waiting for your partner · code KHAT", code = "KHAT", withdraw = true, leave = true, pick = true, solo = true)
        val waitPage = CocosTournamentScreen.page(state(two, waiting), true, "")
        assertEquals(listOf("shelf", "heading", "card", "line", "line", "code", "button", "field", "button", "button", "button", "button"),
            kinds(waitPage))
        val code = blocks(waitPage).single { it.str("kind") == "code" }
        assertEquals("KHAT", code.str("text"))
        assertEquals("K H A T", code.str("spoken"))
        assertEquals(Registration.GIVE_CODE, code.str("note"))
        assertFalse(button(waitPage, x.createTeamTitle)!!.flag("enabled"))
        assertEquals("tourney/leave", button(waitPage, x.leaveTeamTitle)!!.str("action"))
        assertEquals("icons/tourney_leave_team.png", button(waitPage, x.leaveTeamTitle)!!.str("icon"))
        assertEquals("warn", button(waitPage, x.leaveTeamTitle)!!.str("tint"))

        // A team: green team line; only LEAVE TEAM and WITHDRAW; no code panel.
        val team = status(EntryState.REGISTERED, "You're in! 8 registered.", TeamState.TEAM, "Team: Vex & Mara",
            code = "KHAT", withdraw = true, leave = true)
        val teamPage = CocosTournamentScreen.page(state(two, team), true, "")
        assertEquals("Team: Vex & Mara", blocks(teamPage)[4].str("text"))
        assertEquals("ok", blocks(teamPage)[4].str("color"))
        assertEquals(listOf(x.leaveTeamTitle, x.withdrawTitle), buttons(teamPage).map { it.str("text") })
        assertFalse("code" in kinds(teamPage) || "field" in kinds(teamPage))
        // Writing: the buttons wait.
        assertEquals(listOf(false, false), buttons(CocosTournamentScreen.page(state(two, team, writing = true), true, ""))
            .map { it.flag("enabled") })

        // Full: an orange line and nothing to press.
        val full = status(EntryState.FULL, "This tournament is full.")
        val fullPage = CocosTournamentScreen.page(state(two, full), true, "")
        assertEquals("warn", blocks(fullPage)[3].str("color"))
        assertTrue(buttons(fullPage).isEmpty())
        // Demoted: the team line in orange, the notice under it.
        val demoted = status(EntryState.REGISTERED, "You're in! 9 registered.", TeamState.DEMOTED, "That team is full. You're solo.",
            withdraw = true, pick = true, solo = true, create = true)
        val demotedPage = CocosTournamentScreen.page(state(two, demoted, notice = "That team is already full. You're registered solo."), true, "")
        assertEquals("warn", blocks(demotedPage)[4].str("color"))
        assertEquals("That team is already full. You're registered solo.", blocks(demotedPage)[5].str("text"))

        // Needs update: greyed card, an orange line, nothing to press.
        val old = item("t3", TourneyFormat.TWO_V_TWO, joinable = false, line = "Needs update")
        val stale = status(EntryState.NEEDS_UPDATE, "Update this app to join this tournament.")
        val stalePage = CocosTournamentScreen.page(state(old, stale), true, "")
        assertEquals("warn", blocks(stalePage)[3].str("color"))
        assertTrue(blocks(stalePage)[2].flag("greyed"))
        assertTrue(buttons(stalePage).isEmpty())

        // The team buttons reach the client; a write clears the typed code.
        val fake = FakeTournament()
        fake.mutableState.value = state(two, fresh)
        val lobby = CocosTournamentLobby(fake)
        lobby.input("kh", submitted = true)
        assertTrue(lobby.act("tourney/create", ada))
        assertEquals("", lobby.typed)
        assertTrue(lobby.act("tourney/solo", ada))
        fake.mutableState.value = state(two, waiting)
        assertTrue(lobby.act("tourney/leave", ada))
        assertEquals(listOf("create", "solo", "leave"), fake.calls)
    }

    @Test fun needsUpdateCardIsGreyedButSelectable() {
        val stale = item("old", TourneyFormat.ONE_V_ONE, joinable = false, line = "Needs update")
        val fine = item("new", TourneyFormat.ONE_V_ONE)
        val running = item("run", TourneyFormat.ONE_V_ONE, joinable = false, stage = TourneyStatus.RUNNING, line = "Started · round 1 of 3")
        val ui = TournamentUiState(lobby = listOf(fine, stale, running), selectedId = "new", online = true,
            status = status(EntryState.NOT_REGISTERED, "Not registered yet.", register = true))
        val cards = blocks(CocosTournamentScreen.page(ui, true, "")).filter { it.str("kind") == "card" }
        assertEquals(listOf("new", "old", "run"), cards.map { it.str("id") })
        // Swift (TournamentCard): greyed at half opacity but still selectable, so the player can read why.
        assertEquals(listOf(true, true, true), cards.map { it.flag("enabled") }, "a registration that needs an update stays selectable")
        assertEquals(listOf(false, true, false), cards.map { it.flag("greyed") }, "a started card is never greyed: it opens the ladder")
        val fake = FakeTournament()
        fake.mutableState.value = ui
        val lobby = CocosTournamentLobby(fake)
        lobby.act("tourney/select/old", ada)
        lobby.act("tourney/select/run", ada)
        assertEquals(listOf("select:old", "select:run"), fake.calls, "a greyed card can be selected, to read why")
        // Selected, it says why, and nothing can be pressed (the rule gates every action).
        val why = TournamentUiState(lobby = listOf(fine, stale), selectedId = "old", online = true,
            status = status(EntryState.NEEDS_UPDATE, "Update this app to join this tournament."))
        val page = CocosTournamentScreen.page(why, true, "")
        assertEquals("Update this app to join this tournament.", blocks(page).single { it.str("kind") == "line" }.str("text"))
        assertEquals(listOf(false), buttons(page).map { it.flag("enabled") }, "REGISTER shows, greyed (as on iOS)")
    }

    @Test fun teamCodeFiltersKeysAndJoinsOnSubmit() {
        val two = item("t2", TourneyFormat.TWO_V_TWO)
        val fresh = status(EntryState.NOT_REGISTERED, "Not registered yet.", pick = true, solo = true, create = true)
        val fake = FakeTournament()
        fake.mutableState.value = state(two, fresh)
        var changes = 0
        val lobby = CocosTournamentLobby(fake) { changes++ }
        // The field opens the modal dialog: the code keyboard, at most 4 letters, and Enter presses JOIN A TEAM.
        val dialog = CocosTournamentScreen.teamCodeDialog(lobby.typed)
        assertEquals(CocosTournamentScreen.TEAM_CODE_FIELD, dialog.field)
        assertEquals(x.codeAccessibility, dialog.title)
        assertEquals(x.codeLabel, dialog.hint)
        assertEquals(4, dialog.maxLength)
        assertTrue(dialog.codeKeyboard)
        assertEquals("tourney/join", dialog.submitAction)
        // Each key goes through the shared filter as it is typed: "kh!a t" reads KHAT.
        var field = dialog.initial
        val shown = mutableListOf<String>()
        for (key in "kh!a t") {
            field = CocosTournamentScreen.filterInput(dialog.field, field + key)
            shown += field
        }
        assertEquals(listOf("K", "KH", "KH", "KHA", "KHA", "KHAT"), shown)
        assertEquals("KHAT", field)
        assertEquals("anything", CocosTournamentScreen.filterInput("name", "anything"), "other fields pass through")
        // Enter: the field takes the text, then JOIN A TEAM is pressed, once.
        lobby.input(field, submitted = true)
        assertEquals("KHAT", lobby.typed)
        assertEquals("KHAT", blocks(CocosTournamentScreen.page(fake.state.value, true, lobby.typed))
            .single { it.str("kind") == "field" }.str("text"))
        assertTrue(lobby.act(dialog.submitAction!!, ada))
        assertEquals(listOf("join:KHAT"), fake.calls)
        assertEquals("", lobby.typed, "cleared once the entry was written")
        assertTrue(changes > 0)
        // Cancel keeps what was there; Enter while JOIN is greyed (a write in flight) only closes the dialog.
        lobby.input("ABCD", submitted = false)
        assertEquals("", lobby.typed)
        lobby.input("MARA", submitted = true)
        fake.mutableState.value = state(two, fresh, writing = true)
        lobby.act("tourney/join", ada)
        assertEquals(listOf("join:KHAT"), fake.calls)
        assertEquals("MARA", lobby.typed)
    }
}
