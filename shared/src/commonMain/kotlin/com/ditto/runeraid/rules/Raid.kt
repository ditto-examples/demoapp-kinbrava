package com.ditto.runeraid.rules

/**
 * A hand of cards over a fixed deck (docs/01-game-design.md, "Hand"): the first [size] cards
 * of [order] are held; a played card goes to the bottom and the next one slides in.
 */
data class Hand(val order: List<String>, val size: Int) {
    val held: List<String> get() = order.take(size)

    fun holds(cardId: String): Boolean = cardId in held

    fun play(cardId: String): Hand {
        require(holds(cardId)) { "$cardId is not in hand" }
        return copy(order = order.filter { it != cardId } + cardId)
    }

    companion object {
        fun deal(deck: List<String>, size: Int): Hand = Hand(deck, size)
    }
}

enum class CastStatus { OK, NO_POWER, INVALID, NO_TARGET, KNOCKED_DOWN }

/** Heal catch quality (docs/01-game-design.md, "Catch moments"). */
enum class CatchQuality { PERFECT, CAUGHT, MISSED }

/** What the host tells the caster (CastResult) and shows on screen. */
data class CastOutcome(
    val status: CastStatus,
    val cardWireId: Int,
    /** Total damage over every monster hit (Steam Burst splash included). */
    val damage: Int = 0,
    val weaknessHit: Boolean = false,
    val combo: Boolean = false,
    /** Every combo this cast completed, on any monster. */
    val combos: List<Combo> = emptyList(),
    val shattered: Boolean = false,
    val froze: Boolean = false,
    val killed: Boolean = false,
    /** Monsters killed by this cast. */
    val kills: Int = 0,
    /** Index of the monster aimed at (-1 when the card isn't aimed at one monster). */
    val monsterIndex: Int = -1,
    /** The hero a support card landed on (null for attacks). */
    val targetPlayerId: String? = null,
    /** Heal: the catch the recipient's phone must answer. */
    val catchId: Int = 0,
) {
    val ok: Boolean get() = status == CastStatus.OK
}

/** Things that happen on the host, for the screen and for messages to phones. */
sealed class RaidEvent {
    /** A monster hit (or tried to hit) a hero. [guardId] took the hit instead when set. */
    data class MonsterAttack(
        val monsterIndex: Int,
        val targetId: String,
        val damage: Int,
        val blocked: Boolean,
        val dodged: Boolean,
        val guardId: String?,
        /** The hero who actually lost HP (target, or guard) was knocked down. */
        val knockedDown: Boolean,
    ) : RaidEvent()

    data class PoisonTick(val monsterIndex: Int, val damage: Int, val killed: Boolean) : RaidEvent()

    /** Steam Burst splash on every monster. */
    data class Splash(val byId: String, val damage: Int, val kills: Int) : RaidEvent()

    /** Ask [toId]'s phone to catch a heal from [fromId]. */
    data class CatchPrompt(val catchId: Int, val fromId: String, val toId: String, val windowMs: Long) : RaidEvent()

    data class Healed(val fromId: String, val toId: String, val amount: Int, val quality: CatchQuality?) : RaidEvent()

    data class HeroDown(val id: String) : RaidEvent()

    data class HeroUp(val id: String, val revivedBy: String?) : RaidEvent()

    data class LootDropped(val lootId: Int, val itemWireId: Int) : RaidEvent()

    data class LootClaimed(val lootId: Int, val itemWireId: Int, val playerId: String) : RaidEvent()

    data class RoomCleared(val roomIndex: Int, val clean: Boolean, val points: Int) : RaidEvent()
}

data class MonsterView(
    val index: Int,
    val wireId: Int,
    val name: String,
    val tier: MonsterTier,
    val hp: Int,
    val maxHp: Int,
    /** The element whose slot we're in, and whether it's glowing now. */
    val weakness: Element,
    val glowing: Boolean,
    val frozen: Boolean,
    val poisoned: Boolean,
    val marked: Boolean,
) {
    val alive: Boolean get() = hp > 0

    /** 0–100, rounded up while alive so a monster with 1 HP never shows 0%. */
    val hpPercent: Int get() = if (hp <= 0) 0 else maxOf(1, (hp * 100 + maxHp - 1) / maxHp)
}

data class PlayerView(
    val id: String,
    val classId: String,
    /** Power in thousandths of a point. */
    val powerMilli: Int,
    /** Wire ids of the cards held, in order. */
    val hand: List<Int>,
    val hp: Int,
    val maxHp: Int,
    /** Knocked down: milliseconds until back up (0 = standing). */
    val downMs: Long,
    val blocking: Boolean,
    val dodging: Boolean,
    /** Id of the teammate guarding this hero, if any. */
    val guardedBy: String?,
    val taunting: Boolean,
) {
    val down: Boolean get() = downMs > 0
    val hpPercent: Int get() = if (hp <= 0) 0 else maxOf(1, (hp * 100 + maxHp - 1) / maxHp)
}

data class LootView(val lootId: Int, val itemWireId: Int, val name: String, val claimedBy: String?)

data class RoomView(
    val roomIndex: Int,
    val kind: RoomKind,
    val wing: String,
    val monsters: List<MonsterView>,
    val cleared: Boolean,
    val players: List<PlayerView>,
    val loot: List<LootView>,
    val score: Int,
    val combos: Int,
    val knockdowns: Int,
) {
    /** The first living monster (what a card with no target index hits). */
    val monster: MonsterView? get() = monsters.firstOrNull { it.alive } ?: monsters.firstOrNull()
}

/**
 * One Raid table on the host: heroes (power, hand, HP, defenses), the room's monsters, casting,
 * monster attacks, knockdowns, heal catches, loot and score. The host calls [cast] for every Cast
 * in arrival order, [tick] about 20 times a second, [drainEvents] after both, and [view] for
 * each State it sends. Phones never run this. Time is host milliseconds.
 */
class RaidRoom(private val balance: Balance, seed: Long) {
    private class Seat(val classId: String, var power: PowerBar, var hand: Hand, val maxHp: Int) {
        var hp: Int = maxHp
        var downUntilMs: Long = 0
        var blockUntilMs: Long = 0
        var dodgeUntilMs: Long = 0
        var guardBy: String? = null
        var guardUntilMs: Long = 0
        var tauntUntilMs: Long = 0
        fun down(nowMs: Long) = downUntilMs > nowMs || hp <= 0
    }

    private class PendingHeal(val catchId: Int, val fromId: String, val toId: String, val deadlineMs: Long)

    private class Loot(val lootId: Int, val def: LootDef, var claimedBy: String? = null)

    private val rng = SeededRng(seed)
    private val seats = LinkedHashMap<String, Seat>()
    private var monsters: List<MonsterState> = emptyList()
    private var clearedAtMs: Long? = null
    private val events = mutableListOf<RaidEvent>()
    private val pendingHeals = mutableListOf<PendingHeal>()
    private var loot: List<Loot> = emptyList()
    private var nextCatchId = 1
    private var nextLootId = 1
    private var roomKnockdowns = 0

    var roomIndex: Int = 0
        private set
    var kind: RoomKind = RoomKind.NORMAL
        private set
    var wing: String = balance.raid.startWing
    var started: Boolean = false
        private set
    var score: Int = 0
        private set
    var combos: Int = 0
        private set
    var knockdowns: Int = 0
        private set

    val playerCount: Int get() = seats.size

    /** Adds a player (or keeps an existing one's power, hand and HP). False for an unknown class. */
    fun addPlayer(id: String, classId: String, nowMs: Long): Boolean {
        val cls = balance.classes.firstOrNull { it.id == classId } ?: return false
        val existing = seats[id]
        if (existing != null && existing.classId == classId) return true
        seats[id] = Seat(classId, PowerBar.start(nowMs, balance.power), Hand.deal(cls.deck, balance.raid.handSize), cls.raidHp)
        return true
    }

    fun removePlayer(id: String) {
        seats.remove(id)
        seats.values.forEach { if (it.guardBy == id) it.guardBy = null }
    }

    /**
     * Spawns the room's monsters for the players seated now (rescaled every room). [roomKind]
     * null = the next kind in `raid.roomCycle` (until door votes pick it).
     */
    fun startRoom(nowMs: Long, roomKind: RoomKind? = null) {
        kind = roomKind ?: balance.raid.roomCycle[roomIndex % balance.raid.roomCycle.size]
        val players = maxOf(1, seats.size)
        val bracket = balance.scaling.bracket(players)
        val count = bracket.monstersMin + rng.nextInt(bracket.monstersMax - bracket.monstersMin + 1)
        val grunts = balance.monsters.filter { it.wing == wing && it.tier == MonsterTier.GRUNT }
        val elite = balance.monsters.firstOrNull { it.wing == wing && it.tier == MonsterTier.ELITE }
        val defs = buildList {
            if (kind == RoomKind.ELITE && elite != null) add(elite)
            while (size < count) add(grunts[rng.nextInt(grunts.size)])
        }
        val hpPct = if (kind == RoomKind.TREASURE) balance.treasure.hpPct else 100
        monsters = defs.map { def ->
            val weak = balance.wing(def.wing).weaknesses
            val period = (balance.weakness.glowMs + balance.weakness.darkMs) * weak.size
            val offset = rng.nextLongInRange(0, period - 1)
            MonsterState.spawn(def, players, nowMs, balance, cycleOffsetMs = -offset, hpPct = hpPct)
                .copy(nextAttackAtMs = nowMs + Combat.nextAttackDelayMs(bracket, rng))
        }
        loot = emptyList()
        if (kind == RoomKind.TREASURE) {
            seats.forEach { (id, s) -> if (!s.down(nowMs)) healSeat(id, s, balance.treasure.partyHealPct, null, null) }
            val drops = balance.treasure.lootMin + rng.nextInt(balance.treasure.lootMax - balance.treasure.lootMin + 1)
            if (balance.loot.isNotEmpty()) {
                loot = List(drops) { Loot(nextLootId++, balance.loot[rng.nextInt(balance.loot.size)]) }
                loot.forEach { events += RaidEvent.LootDropped(it.lootId, it.def.wireId) }
            }
        }
        clearedAtMs = null
        roomKnockdowns = 0
        started = true
    }

    /**
     * Call regularly (~20 Hz). Lands poison, monster attacks, expired heal catches and
     * knockdown returns, and starts the next room once the pause after a clear is over.
     * True if a new room started.
     */
    fun tick(nowMs: Long): Boolean {
        // Heroes getting back up.
        seats.forEach { (id, s) ->
            if (s.hp <= 0 && s.downUntilMs in 1..nowMs) {
                s.hp = pctOf(s.maxHp, balance.raid.returnHpPct)
                s.downUntilMs = 0
                events += RaidEvent.HeroUp(id, null)
            }
        }
        // Heals nobody caught in time count as a miss.
        pendingHeals.filter { it.deadlineMs <= nowMs }.forEach { resolveHeal(it, CatchQuality.MISSED, nowMs) }

        if (clearedAtMs == null && monsters.isNotEmpty()) {
            monsters = monsters.mapIndexed { i, m ->
                val (dealt, next) = Combat.tickPoison(m, nowMs, balance)
                if (dealt > 0) {
                    val killed = m.alive && !next.alive
                    events += RaidEvent.PoisonTick(i, dealt, killed)
                    if (killed) addPoints(killPoints(m))
                }
                next
            }
            monsters = monsters.mapIndexed { i, m -> attackIfDue(i, m, nowMs) }
            checkCleared(nowMs)
        }

        val cleared = clearedAtMs ?: return false
        if (nowMs - cleared < balance.raid.nextRoomDelayMs) return false
        roomIndex++
        startRoom(nowMs)
        return true
    }

    /**
     * Plays [cardWireId]. [monsterIndex] picks the monster for single-target attacks (-1 = the
     * first living one). [targetPlayerId] picks the teammate for ally cards (null = yourself for
     * allyOrSelf cards).
     */
    fun cast(playerId: String, cardWireId: Int, nowMs: Long, monsterIndex: Int = -1, targetPlayerId: String? = null): CastOutcome {
        val seat = seats[playerId] ?: return CastOutcome(CastStatus.INVALID, cardWireId)
        val card = balance.cardByWireId(cardWireId) ?: return CastOutcome(CastStatus.INVALID, cardWireId)
        if (!seat.hand.holds(card.id)) return CastOutcome(CastStatus.INVALID, cardWireId)
        if (seat.down(nowMs)) return CastOutcome(CastStatus.KNOCKED_DOWN, cardWireId)

        return if (card.isAttack) castAttack(playerId, seat, card, nowMs, monsterIndex)
        else castSupport(playerId, seat, card, nowMs, targetPlayerId)
    }

    private fun pay(seat: Seat, card: CardDef, nowMs: Long): Boolean {
        val paid = seat.power.spend(card.cost, nowMs) ?: return false
        seat.power = paid
        seat.hand = seat.hand.play(card.id)
        return true
    }

    private fun castAttack(playerId: String, seat: Seat, card: CardDef, nowMs: Long, monsterIndex: Int): CastOutcome {
        val wire = card.wireId
        if (clearedAtMs != null) return CastOutcome(CastStatus.NO_TARGET, wire)
        val aimed = when {
            card.targetsAll -> -1
            monsterIndex in monsters.indices && monsters[monsterIndex].alive -> monsterIndex
            else -> monsters.indexOfFirst { it.alive }
        }
        if (!card.targetsAll && aimed < 0) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (card.targetsAll && monsters.none { it.alive }) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (!pay(seat, card, nowMs)) return CastOutcome(CastStatus.NO_POWER, wire)

        val targets = if (card.targetsAll) monsters.indices.filter { monsters[it].alive } else listOf(aimed)
        var damage = 0
        var weakness = false
        var shattered = false
        var froze = false
        var kills = 0
        val combosHit = mutableListOf<Combo>()
        val next = monsters.toMutableList()
        for (i in targets) {
            val r = Combat.resolveHit(next[i], Hit(playerId, card.id, nowMs), balance)
            next[i] = r.monster
            damage += r.damage
            weakness = weakness || r.weaknessHit
            shattered = shattered || r.shattered
            froze = froze || r.froze
            if (r.weaknessHit) addPoints(balance.scoring.weaknessHit)
            if (r.killed) { kills++; addPoints(killPoints(r.monster)) }
            combosHit += r.combos
        }
        monsters = next
        if (Combo.STEAM_BURST in combosHit) {
            val (splash, splashKills) = splashAll(balance.combo.steamBurstDamage)
            damage += splash
            kills += splashKills
            events += RaidEvent.Splash(playerId, splash, splashKills)
        }
        combosHit.forEach { _ -> combos++; addPoints(balance.scoring.combo) }
        if (card.partyHealPct > 0) {
            seats.forEach { (id, s) -> if (!s.down(nowMs)) healSeat(id, s, card.partyHealPct, playerId, null) }
        }
        checkCleared(nowMs)
        return CastOutcome(
            status = CastStatus.OK,
            cardWireId = wire,
            damage = damage,
            weaknessHit = weakness,
            combo = combosHit.isNotEmpty(),
            combos = combosHit,
            shattered = shattered,
            froze = froze,
            killed = kills > 0,
            kills = kills,
            monsterIndex = aimed,
        )
    }

    private fun castSupport(playerId: String, seat: Seat, card: CardDef, nowMs: Long, targetPlayerId: String?): CastOutcome {
        val wire = card.wireId
        val targetId = when (card.target) {
            CardTarget.CASTER -> playerId
            CardTarget.ALLY -> targetPlayerId?.takeIf { it != playerId }
            CardTarget.ALLY_OR_SELF -> targetPlayerId ?: playerId
            CardTarget.MONSTER -> null
        }
        val target = targetId?.let { seats[it] } ?: return CastOutcome(CastStatus.NO_TARGET, wire)
        // Revive needs a knocked-down teammate; everything else a standing one.
        if (card.revive != target.down(nowMs)) return CastOutcome(CastStatus.NO_TARGET, wire)
        if (!pay(seat, card, nowMs)) return CastOutcome(CastStatus.NO_POWER, wire)

        var catchId = 0
        if (card.blockMs > 0) target.blockUntilMs = nowMs + card.blockMs
        if (card.dodgeMs > 0) target.dodgeUntilMs = nowMs + card.dodgeMs
        if (card.tauntMs > 0) target.tauntUntilMs = nowMs + card.tauntMs
        if (card.guardMs > 0) { target.guardBy = playerId; target.guardUntilMs = nowMs + card.guardMs }
        if (card.powerGift > 0) target.power = target.power.gain(card.powerGift, nowMs)
        if (card.revive) {
            target.hp = pctOf(target.maxHp, balance.raid.reviveHpPct)
            target.downUntilMs = 0
            events += RaidEvent.HeroUp(targetId, playerId)
        }
        if (card.healCatch) {
            catchId = nextCatchId++
            pendingHeals += PendingHeal(catchId, playerId, targetId, nowMs + balance.heal.windowMs + balance.heal.graceMs)
            events += RaidEvent.CatchPrompt(catchId, playerId, targetId, balance.heal.windowMs)
        }
        return CastOutcome(CastStatus.OK, wire, targetPlayerId = targetId, catchId = catchId)
    }

    /**
     * The recipient's phone answered a heal catch. [accuracy] is 0..1 (1 = perfect). Returns the
     * HP healed, or null for an unknown or someone else's catch.
     */
    fun catchResult(playerId: String, catchId: Int, success: Boolean, accuracy: Float, nowMs: Long): Int? {
        val heal = pendingHeals.firstOrNull { it.catchId == catchId && it.toId == playerId } ?: return null
        val quality = when {
            !success -> CatchQuality.MISSED
            accuracy >= balance.heal.perfectAccuracy -> CatchQuality.PERFECT
            else -> CatchQuality.CAUGHT
        }
        return resolveHeal(heal, quality, nowMs)
    }

    private fun resolveHeal(heal: PendingHeal, quality: CatchQuality, nowMs: Long): Int {
        pendingHeals.remove(heal)
        val seat = seats[heal.toId] ?: return 0
        if (seat.down(nowMs)) return 0
        val pct = when (quality) {
            CatchQuality.PERFECT -> balance.heal.perfectPct
            CatchQuality.CAUGHT -> balance.heal.catchPct
            CatchQuality.MISSED -> balance.heal.missPct
        }
        return healSeat(heal.toId, seat, pct, heal.fromId, quality)
    }

    /** First tap wins (the host judges by arrival order). True if [playerId] got it. */
    fun claimLoot(playerId: String, lootId: Int, nowMs: Long): Boolean {
        val seat = seats[playerId] ?: return false
        val item = loot.firstOrNull { it.lootId == lootId && it.claimedBy == null } ?: return false
        if (seat.down(nowMs)) return false
        item.claimedBy = playerId
        if (item.def.healPct > 0) healSeat(playerId, seat, item.def.healPct, null, null)
        if (item.def.refillPower) seat.power = seat.power.gain(balance.power.max, nowMs)
        addPoints(balance.scoring.loot)
        events += RaidEvent.LootClaimed(lootId, item.def.wireId, playerId)
        return true
    }

    /** Everything that happened since the last call, in order. */
    fun drainEvents(): List<RaidEvent> {
        val out = events.toList()
        events.clear()
        return out
    }

    fun view(nowMs: Long): RoomView {
        val monsterViews = monsters.mapIndexed { i, m ->
            val def = balance.monster(m.defId)
            val w = Weakness.at(nowMs, m.weaknessCycleStartMs, balance.wing(def.wing).weaknesses, balance.weakness)
            MonsterView(i, def.wireId, def.name, def.tier, m.hp, m.maxHp, w.element, w.glowing && m.alive,
                m.isFrozen(nowMs) && m.alive, m.isPoisoned(nowMs) && m.alive, m.marked && m.alive)
        }
        val players = seats.map { (id, s) ->
            PlayerView(
                id = id,
                classId = s.classId,
                powerMilli = s.power.milliAt(nowMs),
                hand = s.hand.held.map { balance.card(it).wireId },
                hp = s.hp,
                maxHp = s.maxHp,
                downMs = if (s.hp <= 0) (s.downUntilMs - nowMs).coerceAtLeast(1) else 0,
                blocking = s.blockUntilMs > nowMs,
                dodging = s.dodgeUntilMs > nowMs,
                guardedBy = s.guardBy?.takeIf { s.guardUntilMs > nowMs },
                taunting = s.tauntUntilMs > nowMs,
            )
        }
        val lootViews = loot.map { LootView(it.lootId, it.def.wireId, it.def.name, it.claimedBy) }
        return RoomView(roomIndex, kind, wing, monsterViews, cleared = clearedAtMs != null, players = players,
            loot = lootViews, score = score, combos = combos, knockdowns = knockdowns)
    }

    // ---- internals ----

    private fun pctOf(max: Int, pct: Int) = maxOf(1, max * pct / 100)

    private fun healSeat(id: String, seat: Seat, pct: Int, fromId: String?, quality: CatchQuality?): Int {
        val before = seat.hp
        seat.hp = minOf(seat.maxHp, seat.hp + pctOf(seat.maxHp, pct))
        val amount = seat.hp - before
        events += RaidEvent.Healed(fromId ?: id, id, amount, quality)
        return amount
    }

    private fun killPoints(m: MonsterState): Int =
        if (balance.monster(m.defId).tier == MonsterTier.GRUNT) balance.scoring.monsterKill else balance.scoring.eliteKill

    private fun addPoints(points: Int) {
        score += if (kind == RoomKind.ELITE) points * balance.scoring.eliteRoomPct / 100 else points
    }

    private fun splashAll(amount: Int): Pair<Int, Int> {
        var dealt = 0
        var kills = 0
        monsters = monsters.map { m ->
            if (!m.alive) m else {
                val hp = (m.hp - amount).coerceAtLeast(0)
                dealt += m.hp - hp
                if (hp == 0) { kills++; addPoints(killPoints(m)) }
                m.copy(hp = hp)
            }
        }
        return dealt to kills
    }

    private fun checkCleared(nowMs: Long) {
        if (clearedAtMs != null || monsters.isEmpty() || monsters.any { it.alive }) return
        clearedAtMs = nowMs
        pendingHeals.toList().forEach { resolveHeal(it, CatchQuality.MISSED, nowMs) }
        val clean = roomKnockdowns == 0
        val before = score
        if (clean) addPoints(balance.scoring.cleanRoom)
        events += RaidEvent.RoomCleared(roomIndex, clean, score - before)
    }

    private fun attackIfDue(index: Int, m: MonsterState, nowMs: Long): MonsterState {
        if (!m.alive || m.nextAttackAtMs == 0L || m.nextAttackAtMs > nowMs) return m
        val bracket = balance.scaling.bracket(maxOf(1, seats.size))
        // Frozen monsters wait until the freeze ends.
        if (m.isFrozen(nowMs)) return m.copy(nextAttackAtMs = m.frozenUntilMs)
        val standing = seats.filter { !it.value.down(nowMs) }
        val next = m.copy(nextAttackAtMs = nowMs + Combat.nextAttackDelayMs(bracket, rng))
        if (standing.isEmpty()) return next
        val taunter = standing.entries.firstOrNull { it.value.tauntUntilMs > nowMs }
        val (targetId, target) = taunter?.toPair() ?: standing.entries.elementAt(rng.nextInt(standing.size)).toPair()
        val def = balance.monster(m.defId)
        if (taunter != null) target.tauntUntilMs = 0 // a taunt draws one attack

        val event: RaidEvent.MonsterAttack
        when {
            target.dodgeUntilMs > nowMs -> {
                target.dodgeUntilMs = 0
                event = RaidEvent.MonsterAttack(index, targetId, 0, blocked = false, dodged = true, guardId = null, knockedDown = false)
            }
            target.blockUntilMs > nowMs -> {
                target.blockUntilMs = 0
                event = RaidEvent.MonsterAttack(index, targetId, 0, blocked = true, dodged = false, guardId = null, knockedDown = false)
            }
            else -> {
                val guardId = target.guardBy?.takeIf { target.guardUntilMs > nowMs && seats[it]?.down(nowMs) == false }
                val hurtId = guardId ?: targetId
                val hurt = seats.getValue(hurtId)
                val damage = if (guardId != null) maxOf(1, def.damage * balance.effects.guardDamagePct / 100) else def.damage
                if (guardId != null) { target.guardBy = null; target.guardUntilMs = 0 }
                hurt.hp = (hurt.hp - damage).coerceAtLeast(0)
                val downed = hurt.hp == 0
                if (downed) knockDown(hurtId, hurt, nowMs)
                event = RaidEvent.MonsterAttack(index, targetId, damage, blocked = false, dodged = false, guardId = guardId, knockedDown = downed)
            }
        }
        events += event
        return next.copy(lastAttack = Setup(targetId, nowMs))
    }

    private fun knockDown(id: String, seat: Seat, nowMs: Long) {
        seat.downUntilMs = nowMs + balance.raid.knockdownMs
        seat.blockUntilMs = 0; seat.dodgeUntilMs = 0; seat.tauntUntilMs = 0
        seat.guardBy = null
        knockdowns++
        roomKnockdowns++
        pendingHeals.filter { it.toId == id }.forEach { pendingHeals.remove(it) }
        events += RaidEvent.HeroDown(id)
    }
}
