package com.ditto.runeraid.net

import com.ditto.runeraid.tournament.TourneyEntryDoc
import com.ditto.runeraid.tournament.TourneyStatus
import kotlinx.coroutines.launch

/**
 * The phone lobby's choices that are not registration rules (those are the shared `Registration`): which tournament is
 * selected, which one `--es tourney register` enters. Used by [TournamentClient]. Twin of RRFormat `Tourney.Pick`
 * (TourneyPick.swift, same vectors in `TourneyPickTest`).
 */
object TourneyPick {
    /**
     * The tournament the lobby shows. [listed]: the lobby's ids, newest first; [mine]: those this phone has a live entry
     * in. The player's pick while it is listed, or while it is a closed tournament [kept] holds ([closed]: its closed
     * line, "This tournament was cancelled.", shows in place of a card); else the newest one this phone is in (a
     * tournament opening later on the mesh doesn't take a registered phone away from its own), else the newest; with
     * nothing listed the last pick stays. [done]: finished tournaments, which never take the "mine" preference (a phone
     * that played the last final moves on to a newer registration; a running tournament it is in still keeps it).
     */
    fun selected(picked: String?, listed: List<String>, mine: Set<String> = emptySet(), done: Set<String>,
                 closed: Set<String> = emptySet(), running: Set<String> = emptySet()): String? =
        if (picked != null && (picked in listed || picked in closed)) picked
        else listed.firstOrNull { it in mine && it in running }
            ?: listed.firstOrNull { it in mine && it !in done } ?: listed.firstOrNull() ?: picked

    /**
     * The lobby's RUNNING tournaments this phone is an entrant of ([kept]'s `mineRunning`); a done, cancelled or
     * registration one never counts. Items: (id, mine, stage). Twin of RRFormat `Tourney.Pick.mineRunning`.
     */
    fun mineRunning(items: List<Triple<String, Boolean, TourneyStatus>>): Set<String> =
        items.filter { it.second && it.third == TourneyStatus.RUNNING }.map { it.first }.toSet()

    /**
     * The player's pick after a look. [left]: the selected tournament that left the lobby in this look ([TourneyPick.left]);
     * [closed]: those of [left] and [picked] that now read closed (cancelled, started, over: the shared
     * `Registration.status`); [before]: the lobby's ids before this look. A selected tournament that leaves closed stays
     * picked so its line shows, whatever else is listed (D1: a cancelled running 2v2 no longer jumps to the same host's
     * finished 1v1), until a tournament the lobby didn't list before appears (a new registration; never a done one
     * holding the phone) or the player taps a card. One that left without a closed line (its host gone) is let go
     * while anything is listed. [mineRunning]: the listed RUNNING tournaments this phone is an entrant of (D1 M2, phase
     * 4): while there is one, a kept closed pick that is not one of them is let go, so [selected] returns the phone's own
     * running tournament (a called match must be on screen); a listed pick (a tap on another card) is never let go. Twin
     * of RRFormat `Tourney.Pick.kept`.
     */
    fun kept(picked: String?, left: String?, closed: Set<String>, before: List<String>, listed: List<String>,
             mineRunning: Set<String>): String? {
        val fresh = listed.any { it !in before }
        val release = { id: String -> fresh || (mineRunning.isNotEmpty() && id !in mineRunning) }
        if (left != null && left in closed) return if (release(left)) null else left
        if (picked == null || picked in listed) return picked
        if (picked in closed) return if (release(picked)) null else picked
        return if (listed.isEmpty()) picked else null
    }

    /**
     * The selected tournament left the lobby in this look (cancelled, started, over, or its host gone): its id, so the
     * phone can say why once. [before]: the lobby's ids before this look. A pick that was not in the lobby before (a
     * closed one carried under an empty lobby) is never announced again.
     */
    fun left(previous: String?, before: List<String>, listed: List<String>): String? =
        previous?.takeIf { it in before && it !in listed }

    /**
     * The lobby's notice ("That team is already full. You're registered solo.", a failed write, a closed tournament's
     * line) is about the tournament that was selected when it was said ([shownFor]): it shows only while that one is
     * still selected and listed. A new tournament, or the selected one closing, drops it (fix4: a demoted phone kept the
     * full-team line in the next tournament, where it wasn't registered). Twin of RRFormat `Tourney.Pick.notice`.
     */
    fun notice(line: String?, shownFor: String?, selected: String?, listed: List<String>): String? =
        line?.takeIf { selected != null && shownFor == selected && selected in listed }

    /**
     * The tournaments this phone may write its entry in: only those still in registration. A started (running, done,
     * cancelled) or unknown one ([stage] null = not seen) is left alone, so no phone writes after it sees the bracket
     * (every automatic write goes through this). In [ids]' order. Twin of RRFormat `Tourney.Pick.writable`.
     */
    fun writable(ids: List<String>, stage: (String) -> TourneyStatus?): List<String> =
        ids.filter { stage(it) == TourneyStatus.REGISTRATION }

    /** `--es tourney register`: the newest joinable tournament ([items] newest first, id to joinable), or null. */
    fun launchTarget(items: List<Pair<String, Boolean>>): String? = items.firstOrNull { it.second }?.first

    /**
     * The tournaments whose entry this phone rewrites with no team code now: its live entries the shared rule reads as
     * DEMOTED ([demoted]), skipping one with a write in flight ([inFlight]; it is looked at again once that write is back).
     * In [live]'s order.
     */
    fun codesToClear(live: List<String>, inFlight: (String) -> Boolean, demoted: (String) -> Boolean): List<String> =
        live.filter { !inFlight(it) && demoted(it) }
}

/**
 * The entry already names this hero (id, name, class and portrait): a hero change that doesn't differ needs no rewrite
 * (the app announces the selected hero at every launch). Twin of RRFormat `Tourney.EntryDoc.carries`.
 */
fun TourneyEntryDoc.carries(heroId: String, name: String, heroClass: String, portraitId: Int): Boolean =
    this.heroId == heroId && this.name == name && this.heroClass == heroClass && this.portraitId == portraitId

/**
 * This phone's entry writes that have not come back through its observer yet, one per tournament (the newest). Until
 * one does, it is the base for the next write (a hero change straight after REGISTER keeps the place in line), it
 * decides whether the entry is live (a REGISTER or WITHDRAW in flight), and REGISTER / WITHDRAW taps for that
 * tournament are ignored. A failed or timed-out write is dropped. Not thread-safe: [TournamentClient] uses it on the
 * main thread only. Twin of RRFormat `Tourney.PendingEntries`.
 */
class PendingEntries {
    private val docs = HashMap<String, TourneyEntryDoc>()

    fun wrote(e: TourneyEntryDoc) { docs[e.tournamentId] = e }

    /** The observer's copy of this phone's entry in [tournamentId]: the write is settled when it is the same. */
    fun readBack(tournamentId: String, doc: TourneyEntryDoc?) {
        if (doc != null && docs[tournamentId] == doc) docs.remove(tournamentId)
    }

    /** A write that failed or never came back: cleared, unless a newer write has replaced it. */
    fun dropped(e: TourneyEntryDoc) {
        if (docs[e.tournamentId] == e) docs.remove(e.tournamentId)
    }

    fun inFlight(tournamentId: String): Boolean = tournamentId in docs

    /** The base for the next write: the pending entry, else the one read back. */
    fun previous(tournamentId: String, readBack: TourneyEntryDoc?): TourneyEntryDoc? = docs[tournamentId] ?: readBack

    /** Live: a pending entry that isn't withdrawn; with none pending, what the shared rule says of the read-back one. */
    fun isLive(tournamentId: String, readBackLive: Boolean): Boolean = docs[tournamentId]?.let { !it.withdrawn } ?: readBackLive

    /** Tournaments with a write in flight, sorted. */
    val ids: List<String> get() = docs.keys.sorted()

    fun clear() = docs.clear()
}

/**
 * This phone's entry writes for one tournament run one after another, in the order they were asked for (fix5 N3).
 * Every write is a full `INSERT … ON ID CONFLICT DO UPDATE` of the same document and is retried after 1 s and 2 s, so
 * without the chain a REGISTER whose first try failed could land after the WITHDRAW of CLEAR PLAYERS that followed it,
 * and bring the entry back to life with nobody to withdraw it. Call [run] from one thread (the main thread in
 * [TournamentClient]): the order is the order of the calls. Twin of RRFormat's `Tourney.WriteChain`.
 */
class WriteChain {
    private val last = HashMap<String, kotlinx.coroutines.Job>()

    /** Starts [block] in [scope] on [context] once every earlier one for [key] (a tournament id) has finished. */
    fun run(scope: kotlinx.coroutines.CoroutineScope, key: String, context: kotlin.coroutines.CoroutineContext,
            block: suspend () -> Unit): kotlinx.coroutines.Job {
        val previous = last[key]
        val job = scope.launch(context) {
            previous?.join()
            block()
        }
        last[key] = job
        return job
    }
}

