package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.Balance

/** Shared tournament test fixtures: documents, entries, registration views and running (frozen) tournaments. */
internal fun tourneyDoc(format: TourneyFormat, status: TourneyStatus) = TourneyDoc(
    tournamentId = "T", hostPeerKey = "pk", hostName = "Booth iPad", format = format, status = status,
    rules = 7, protocol = 9, eventName = "", tableLabel = "", seed = 42,
    removed = emptyMap(), createdAtMs = 0, updatedAtMs = 0,
)

internal fun tourneyEntry(
    id: String, cls: String, at: Long, code: String = "", creator: Boolean = false,
    name: String = id.uppercase(), bot: Boolean = false,
) = TourneyEntryDoc(
    tournamentId = "T", playerId = id, heroId = "hero-$id", name = name, heroClass = cls, portraitId = 3,
    peerKey = "peer-$id", deviceCode = "DEV-$id", registeredAtMs = at, withdrawn = false, rules = 7, protocol = 9,
    teamCode = code, teamAtMs = at, bot = bot, teamCreator = creator,
)

internal fun pid(i: Int) = "p" + i.toString().padStart(2, '0')

internal fun view1v1(n: Int, status: TourneyStatus = TourneyStatus.REGISTRATION, reversed: Boolean = false): RegistrationView {
    val es = (1..n).map { tourneyEntry(pid(it), "mage", it.toLong()) }
    return Registration.view(tourneyDoc(TourneyFormat.ONE_V_ONE, status), if (reversed) es.reversed() else es)
}

internal fun view2v2(n: Int, status: TourneyStatus = TourneyStatus.REGISTRATION): RegistrationView =
    Registration.view(tourneyDoc(TourneyFormat.TWO_V_TWO, status), (1..n).map { tourneyEntry(pid(it), "mage", it.toLong()) })

internal fun registration1v1(n: Int): TourneyDoc = view1v1(n).tournament

/** A RUNNING tournament frozen by [Ladder.freeze] over [n] solo entries; [bots] (player ids) are bot entries, [names] override hero names. */
internal fun runningDoc(
    format: TourneyFormat, n: Int, bots: Set<String> = emptySet(), names: Map<String, String> = emptyMap(),
    status: TourneyStatus = TourneyStatus.RUNNING,
): TourneyDoc {
    val reg = tourneyDoc(format, TourneyStatus.REGISTRATION)
    val es = (1..n).map { tourneyEntry(pid(it), "mage", it.toLong(), name = names[pid(it)] ?: pid(it).uppercase(), bot = pid(it) in bots) }
    val b = Ladder.freeze(Registration.view(reg, es), Balance.default)!!
    return reg.copy(status = status, entrants = b.entrants, teams = b.teams, matches = b.matches, champion = b.champion, startedAtMs = 1)
}

internal fun running1v1(n: Int, bots: Set<String> = emptySet(), names: Map<String, String> = emptyMap()) =
    runningDoc(TourneyFormat.ONE_V_ONE, n, bots, names)

internal fun running2v2(n: Int, bots: Set<String> = emptySet(), names: Map<String, String> = emptyMap()) =
    runningDoc(TourneyFormat.TWO_V_TWO, n, bots, names)

/**
 * Merges a [LadderChange] as the document merge would: changed matches by id, the champion, and DONE with it; a
 * [LadderChange.reopen] clears the champion and goes back to RUNNING (PLAY AGAIN on the final, phase 6).
 */
internal fun TourneyDoc.applied(change: LadderChange): TourneyDoc {
    val byId = change.matches.associateBy { it.id }
    return copy(
        matches = matches.map { byId[it.id] ?: it },
        champion = if (change.reopen) null else change.champion ?: champion,
        status = when {
            change.reopen -> TourneyStatus.RUNNING
            change.champion != null -> TourneyStatus.DONE
            else -> status
        },
    )
}

/** Seat states for [matchId]'s seats (phase 6): [ready] player ids ready, every phone connected, no clock. */
internal fun seatStates(t: TourneyBracket, matchId: String?, ready: Set<String>): List<SeatState> =
    matchId?.let { Match.seats(t, it) }.orEmpty().map { SeatState(it.playerId, it.playerId in ready, true, null, null) }

/** Seat states for the called or live match of [t]. */
internal fun seatStates(t: TourneyBracket, ready: Set<String>): List<SeatState> = seatStates(t, Match.current(t)?.id, ready)

/** The team in slot [side] of match [matchId] (1v1: the player id). */
internal fun TourneyDoc.playerIn(matchId: String, side: Side): String {
    val m = matches.first { it.id == matchId }
    return (if (side == Side.A) m.teamA else m.teamB)!!
}
