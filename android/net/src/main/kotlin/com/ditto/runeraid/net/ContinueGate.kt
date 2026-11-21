package com.ditto.runeraid.net

/**
 * The room results screen's CONTINUE (docs/superpowers/specs/2026-11-20-room-results-design.md): one
 * ContinueRoom per room, never a late one (the next room already started) and none for the boss room's
 * results (VICTORY follows). Once sent, the button reads "Waiting for others…" for that room, whatever the
 * host's readiness updates say in the meantime. A new session (Welcome after a reconnect) forgets the send:
 * the host's replayed results say whether it has our CONTINUE. Twin of RRFormat's `ContinueGate`.
 */
class ContinueGate {
    /** The room whose results are up (null = a room is being fought, or the lobby). */
    var openRoom: Int? = null
        private set
    /** The open results are the boss room's: the raid is won, nothing to continue. */
    var lastRoom = false
        private set
    private var sentRoom = -1
    /** The room the last PhaseChange ROOM started: results for an earlier room are stale. */
    private var roomFloor = 0

    /** Results are on screen (the boss room's included). */
    val open: Boolean get() = openRoom != null
    /** Between rooms: results that wait for a CONTINUE (actions are refused by the host meanwhile). */
    val betweenRooms: Boolean get() = openRoom != null && !lastRoom
    /** This phone continued (or the host says it did): "Waiting for others…". */
    val waiting: Boolean get() = betweenRooms && sentRoom >= openRoom!!
    /** The CONTINUE button is live. */
    val canContinue: Boolean get() = betweenRooms && sentRoom < openRoom!!

    /** A RoomResults. False (ignored) when it is for a room that is already over. */
    fun onResults(roomIndex: Int, lastRoom: Boolean, mineContinued: Boolean): Boolean {
        if (roomIndex < roomFloor) return false
        openRoom = roomIndex
        this.lastRoom = lastRoom
        if (mineContinued) sentRoom = maxOf(sentRoom, roomIndex)
        return true
    }

    /** A PhaseChange ROOM: a later room closes the results. */
    fun onRoomStarted(roomIndex: Int) {
        roomFloor = maxOf(roomFloor, roomIndex)
        if (openRoom?.let { roomIndex > it } == true) { openRoom = null; lastRoom = false }
    }

    /** A Welcome (a new session with the host). */
    fun onWelcome() { sentRoom = -1 }

    /** The lobby or leaving the table: a new raid starts at room 0. */
    fun reset() { openRoom = null; lastRoom = false; sentRoom = -1; roomFloor = 0 }

    /**
     * A CONTINUE tap (a bot's names its [roomIndex]): the room index to send in ContinueRoom, remembered, or
     * null when there is nothing to send (no results, the boss room's, another room's, or already sent).
     */
    fun trySend(roomIndex: Int? = null): Int? {
        val room = openRoom ?: return null
        if (!canContinue || (roomIndex != null && roomIndex != room)) return null
        sentRoom = room
        return room
    }
}
