package com.ditto.runeraid.net

import com.ditto.runeraid.proto.RoomKind
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.Wing
import com.ditto.runeraid.rules.Balance

/**
 * The room results screen (docs/superpowers/specs/2026-11-20-room-results-design.md) as the host's RoomResults
 * says it, with the wing's name; the screen adds each seat's name and portrait from the latest State. After the
 * boss ([lastRoom]) it holds the whole run's totals and leads into VICTORY. Twin of RRNet's `RoomResultsBoard`.
 */
data class RoomResultsBoard(
    val roomIndex: Int,
    /** "normal", "elite", "treasure" or "boss". */
    val kind: String,
    val wingName: String,
    val roomCount: Int,
    val roomPoints: Int,
    val score: Int,
    val roomMs: Int,
    val runMs: Int,
    val combos: Int,
    val runCombos: Int,
    /** One per seated hero, in slot order. */
    val rows: List<Row>,
    val ready: Int,
    val needed: Int,
    /** Ms before the timeout moves the table on, at [receivedAtMs] (0 for the boss room's). */
    val msLeft: Int,
    val lastRoom: Boolean,
    val receivedAtMs: Long,
) {
    data class Stats(val damage: Int, val healing: Int, val saves: Int)
    data class Row(val slot: Int, val room: Stats, val run: Stats, val continued: Boolean, val away: Boolean)

    /** The numbers the table shows: this room's, or the whole run's after the boss. */
    fun stats(row: Row): Stats = if (lastRoom) row.run else row.room

    /** Whole seconds before the timeout at [nowMs] (counted down locally from [msLeft]). */
    fun secondsLeft(nowMs: Long): Int = ((msLeft - (nowMs - receivedAtMs).coerceAtLeast(0)).coerceAtLeast(0) + 999).toInt() / 1000

    /** "ROOM 2 CLEAR · Fungal Cavern" (" · ELITE" for an elite or treasure room); the boss room: "BOSS CLEAR · …". */
    val title: String get() {
        val tag = if (kind == "elite" || kind == "treasure") " · ${kind.uppercase()}" else ""
        return (if (lastRoom || kind == "boss") "BOSS CLEAR" else "ROOM ${roomIndex + 1} CLEAR") + " · $wingName" + tag
    }

    companion object {
        fun of(r: RoomResults, balance: Balance, receivedAtMs: Long): RoomResultsBoard {
            fun stats(s: com.ditto.runeraid.proto.HeroStats?) = Stats(s?.damage ?: 0, s?.healing ?: 0, s?.saves ?: 0)
            val wingId = if (r.wing == Wing.WING_UNSPECIFIED) "" else r.wing.name.removePrefix("WING_").lowercase()
            val wingName = balance.wings.firstOrNull { it.id == wingId }?.name
                ?: wingId.split('_').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            val kind = when (r.room_kind) {
                RoomKind.ROOM_KIND_ELITE -> "elite"
                RoomKind.ROOM_KIND_TREASURE -> "treasure"
                RoomKind.ROOM_KIND_BOSS -> "boss"
                else -> "normal"
            }
            return RoomResultsBoard(
                roomIndex = r.room_index, kind = kind, wingName = wingName, roomCount = r.room_count,
                roomPoints = r.room_points, score = r.score, roomMs = r.room_ms, runMs = r.run_ms,
                combos = r.combos, runCombos = r.run_combos,
                rows = r.heroes.map { Row(it.slot, stats(it.room), stats(it.run), it.continued, it.away) }.sortedBy { it.slot },
                ready = r.ready, needed = r.needed, msLeft = r.ms_left, lastRoom = r.last_room, receivedAtMs = receivedAtMs,
            )
        }
    }
}
