package com.ditto.runeraid.bot

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.EMBEDDED_BALANCE_JSON
import kotlinx.serialization.json.Json

internal expect class NativeRaidBot(balance: String, skill: Int, classId: String, seed: Long, perfect: Boolean, player: Boolean) {
    fun step(op: Int, now: Long, a: Long, b: Long, c: Long, fields: LongArray): LongArray
}

// Mirrors rr_raid_bot_op in cpp/rules/include/rrraid_bot.h.
internal enum class BotOp { DECIDE, COUNTER, RESULTS_MOVE, WANTS_LOOT, RESET_BRAIN, IGNORE_RECOVERY,
    REACTION, READ, DRAG, RANDOM, SEATED, WELCOME, REFUSED, PHASE, STATE, ACK, RESULTS, CATCH,
    RESET_PLAYER, TICK, GESTURES }

private val emptyFields = LongArray(0)
private val balanceCodec = Json { encodeDefaults = true; explicitNulls = false }
internal fun Balance.botConfiguration(): String =
    if (this === Balance.default) EMBEDDED_BALANCE_JSON else balanceCodec.encodeToString(Balance.serializer(), this)

internal fun NativeRaidBot.call(op: BotOp, now: Long = 0, a: Long = 0, b: Long = 0, c: Long = 0,
                                fields: LongArray = emptyFields): LongArray = step(op.ordinal, now, a, b, c, fields)
internal fun Boolean.word(): Long = if (this) 1 else 0
internal fun Long.slotOrNull(): Int? = if (this < 0) null else toInt()

internal fun BotView.fields(): LongArray {
    val data = LongArray(11 + monsters.size * 13 + heroes.size * 8 + hand.size + belt.size + loot.size)
    var offset = 0
    fun add(value: Int) { data[offset++] = value.toLong() }
    fun flag(value: Boolean) { data[offset++] = value.word() }
    add(mySlot); add(powerMilli); add(catchId ?: -1); data[offset++] = catchDeadlineMs
    flag(interruptReady); flag(lethalSignatures)
    add(monsters.size); add(heroes.size); add(hand.size); add(belt.size); add(loot.size)
    for (m in monsters) {
        add(m.index); flag(m.alive); add(m.hpPct); add(m.glow?.ordinal?.plus(1) ?: 0)
        flag(m.frozen); flag(m.poisoned); flag(m.marked); add(m.abilityWireId ?: 0)
        data[offset++] = m.abilityMsLeft; add(m.abilityTarget ?: -2); flag(m.boss); add(m.abilityDamage); add(m.wireId)
    }
    for (h in heroes) {
        add(h.slot); add(h.hp); add(h.maxHp); add(h.life.ordinal + 1); flag(h.away); flag(h.shielded); flag(h.taunting); flag(h.guarded)
    }
    hand.forEach(::add); belt.forEach(::add); loot.forEach(::add)
    return data
}
