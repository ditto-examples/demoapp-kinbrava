package com.ditto.runeraid.rules

import kotlinx.serialization.json.*

/** What happened in an [ArenaRoom], in order ([ArenaRoom.drainEvents]). */
sealed class ArenaRoomEvent {
    data class SelfCast(val slot: Int, val cardWireId: Int) : ArenaRoomEvent()
    /**
     * [targetSlot] is the hero who took the hit (lost HP), [aimedSlot] the hero the caster aimed at: they differ only for
     * a guarded hit, where the target is the guard (Guard Ally) and the aimed hero its partner.
     */
    data class Hit(val casterSlot: Int, val targetSlot: Int, val aimedSlot: Int, val cardWireId: Int, val damage: Int, val weakness: Boolean,
                   val blocked: Boolean, val reflected: Int, val knockedOut: Boolean) : ArenaRoomEvent()
    /**
     * 2v2: a partner card landed on [targetSlot] (the caster's partner): [healed] HP gained (Heal, Revive, Holy Nova's
     * party heal), [power] whole points gained after the bar's cap (Mana Gift; rounded to the nearest point), [revived], [shielded] (Divine Shield), [guarded] (Guard Ally).
     */
    data class Assist(val casterSlot: Int, val targetSlot: Int, val cardWireId: Int, val healed: Int, val power: Int,
                      val revived: Boolean, val shielded: Boolean, val guarded: Boolean) : ArenaRoomEvent()
    data class Poison(val slot: Int, val damage: Int) : ArenaRoomEvent()
    data class KnockedOut(val slot: Int, val atMs: Long) : ArenaRoomEvent()
    data class Finished(val result: ArenaRoomResult) : ArenaRoomEvent()
}

@kotlinx.serialization.Serializable
enum class ArenaRoomEnd { KNOCKOUT, TIME_HP, TIME_DAMAGE, REPLAY, FORFEIT }

/** winnerTeam null = no winner (REPLAY). Lists are per slot; damageDealt counts hits and the poison that slot applied. */
@kotlinx.serialization.Serializable
data class ArenaRoomResult(val winnerTeam: Int?, val how: ArenaRoomEnd, val hpPerMille: List<Int>, val damageDealt: List<Int>, val endedAtMs: Long)

/**
 * heroes per slot. In view(slot) only that slot keeps its hand; it and its 2v2 partner keep powerMilli (Mana Gift reads
 * it); the others have hand = emptyList(), powerMilli = 0.
 */
data class ArenaRoomView(val heroes: List<ArenaHeroView>, val remainingMs: Long, val result: ArenaRoomResult?)

/**
 * The host-run PvP match (tournament): every [ArenaHero] on one clock, the host's, driven the way [RaidRoom]
 * drives a raid. A hit is the phones' three steps in one go: the caster's [ArenaHero.prepareCast], the target's
 * [ArenaHero.receiveHit] (multiplier 1), the caster's [ArenaHero.recordHit].
 *
 * classIds per slot, 2 (1v1: slot 0 = team 0, slot 1 = team 1) or 4 (2v2: slots 0–1 team 0, slots 2–3 team 1; the
 * partner is the other slot of my team, [partnerOf]). startMs: when the countdown ended.
 *
 * Numbers: 1v1 plays [fileBalance] with its `tournament` overrides ([Balance.forTournament]) and each class's `arenaDeck`;
 * 2v2 adds the `twoVTwo` overrides ([Balance.forTwoVTwo]) and deals each class's `arena2v2Deck`. The phones' Arena keeps today's.
 *
 * Targets (plan phase 7, Decisions 2–3): an attack needs a standing opponent; an "all" card (`targetsAll`: Holy Nova,
 * Venom Cloud) hits every standing opponent, the named one first, and Holy Nova's party heal heals my partner too.
 * Partner cards in 2v2 land at once on the partner: an `ally` card only there; an `allyOrSelf` card there when the
 * target is the partner, else on me (its self form, as every non-attack in 1v1). Heal heals `soloHealPct`, Divine Shield
 * blocks the next hit within `blockMs`, Mana Gift gives `powerGift` (capped), Guard Ally takes the partner's next hit
 * within `guardMs` at `guardDamagePct` with the partner's weakness (the partner's own block or dodge comes first; a
 * knocked-out guard takes nothing), Revive brings a knocked-out partner back at `twoVTwo.arenaReviveHpPct`. A partner
 * card at a knocked-out partner (but Revive), Revive at a standing one, an `ally` card in 1v1, and in 2v2 any non-attack at
 * an opponent's slot are NO_TARGET. An "all" card skips a hero an earlier strike of the same cast knocked out (a guard
 * that took the named target's hit). A Revive also ends any guard the revived hero had placed before going down.
 *
 * The end (spec "No draws"), checked in [tick] and after every cast: a team with every hero knocked out loses
 * (KNOCKOUT); at startMs + matchMs the higher team HP share wins (TIME_HP), then more damage dealt (TIME_DAMAGE; hits
 * plus poison ticks, each tick credited to the hero who applied that poison),
 * else REPLAY; [forfeit] gives the other team the win (FORFEIT). After the end nothing changes: casts are INVALID,
 * [tick] and [forfeit] do nothing, views show the end, and [ArenaRoomEvent.Finished] is emitted once.
 *
 * Time never goes back: every call's nowMs below the largest seen (at least startMs) counts as that largest.
 */
class ArenaRoom internal constructor(fileBalance: Balance, classIds: List<String>, private val startMs: Long, botSlots: Set<Int>, drawSeed: Long = startMs) {
    @Throws(IllegalArgumentException::class)
    constructor(fileBalance: Balance, classIds: List<String>, startMs: Long) : this(fileBalance, classIds, startMs, emptySet())

    val slots = classIds.size
    init { require(slots == 2 || slots == 4) { "A match has 2 or 4 heroes, not $slots" } }
    val numbers = if (slots == 4) fileBalance.forTwoVTwo() else fileBalance.forTournament()
    private val botMask = botSlots.filter { it in classIds.indices }.fold(0) { mask, slot -> mask or (1 shl slot) }
    internal val native = NativeArenaRoom(fileBalance.nativeJsonBytes, buildJsonObject {
        put("classes", Json.encodeToJsonElement(classIds))
        put("drawKey", drawSeed.toString())
    }.toString().encodeToByteArray(),
        botMask, startMs)
    fun teamOf(slot: Int): Int = native.team(slot)
    fun partnerOf(slot: Int): Int? = native.partner(slot).takeIf { it >= 0 }
    fun cast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long) =
        CastStatus.entries[native.cast(slot, cardWireId, targetSlot, nowMs)]
    internal fun matchCast(slot: Int, cardWireId: Int, targetSlot: Int, nowMs: Long) =
        CastStatus.entries[native.matchCast(slot, cardWireId, targetSlot, nowMs)]
    internal fun forfeitSlot(slot: Int, nowMs: Long) = native.forfeitSlot(slot, nowMs)
    fun tick(nowMs: Long) = native.tick(nowMs)
    fun forfeit(team: Int, nowMs: Long) = native.forfeit(team, nowMs)
    fun teamShare(team: Int): Int = native.teamShare(team)
    private var finalResult: ArenaRoomResult? = null
    val result: ArenaRoomResult? get() {
        finalResult?.let { return it }
        val r = native.result()
        if (r[0] == 0L) return null
        val hp = (0 until slots).map { slot -> native.view(slot, r[3]).let { it[0] * 1000 / it[1] } }
        return ArenaRoomResult(r[1].toInt().takeIf { it >= 0 }, ArenaRoomEnd.entries[r[2].toInt() - 1], hp,
            (0 until slots).map(native::damage), r[3]).also { finalResult = it }
    }
    fun view(slot: Int, nowMs: Long) = readView(slot, nowMs, forBot = false)
    internal fun botView(slot: Int, nowMs: Long) = readView(slot, nowMs, forBot = true)
    private fun readView(slot: Int, nowMs: Long, forBot: Boolean): ArenaRoomView {
        val partner = partnerOf(slot)
        val heroes = (0 until slots).map { i ->
            val v = native.view(i, nowMs)
            val hand = when {
                i != slot -> emptyList()
                forBot -> native.hand(i).filter { native.acceptsRegen(i, it) }
                else -> native.hand(i).asList()
            }
            ArenaHeroView(v[0], v[1], if (i == slot || i == partner) v[2] else 0,
                hand, Element.entries[v[3]],
                v[4] != 0, v[0] == 0, v[5] != 0, v[6] != 0, v[7] != 0, v[8] != 0, v[9] != 0,
                effects = if (forBot) "" else native.effects(i, nowMs))
        }
        return ArenaRoomView(heroes, native.remaining(), result)
    }
    fun spectatorView(nowMs: Long) = view(-1, nowMs)
    fun drainEvents(): List<ArenaRoomEvent> = buildList {
        while (true) {
            val e = native.nextEvent() ?: break
            val caster = e[1].toInt(); val target = e[2].toInt(); val card = e[4].toInt()
            add(when (e[0].toInt()) {
                1 -> ArenaRoomEvent.Hit(caster, target, e[3].toInt(), card, e[5].toInt(), e[6] != 0L,
                    e[7] != 0L, e[8].toInt(), e[9] != 0L)
                2 -> ArenaRoomEvent.Assist(caster, target, card, e[10].toInt(), e[11].toInt(), e[12] != 0L, e[13] != 0L, e[14] != 0L)
                3 -> ArenaRoomEvent.Poison(target, e[5].toInt())
                4 -> ArenaRoomEvent.SelfCast(caster, card)
                5 -> ArenaRoomEvent.KnockedOut(target, e[15])
                6 -> ArenaRoomEvent.Finished(requireNotNull(result))
                else -> error("Unknown Arena room event")
            })
        }
    }
}
