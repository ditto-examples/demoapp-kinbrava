package com.ditto.runeraid.desktop

import com.ditto.runeraid.bot.BotPlayer
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.bot.RaidWire
import com.ditto.runeraid.proto.*
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.RaidEvent
import com.ditto.runeraid.rules.RaidRoom
import com.ditto.runeraid.stats.RecordDocs
import com.ditto.runeraid.stats.RunRecords
import com.ditto.runeraid.stats.RunSeat
import com.google.gson.Gson
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.random.Random

private data class BoothConfig(val seats: List<RunSeat>, val runId: String, val hostCode: String,
    val botSlots: List<Int>?,val votes: List<String>?,val eventName: String?,val tableLabel: String?,val directory: String, val difficulty: String, val office: Boolean)

internal class DesktopRaid(classes: List<String>, hosted: Boolean) {
    private val balance = Balance.default
    private val seed = Random.nextLong()
    private val room = RaidRoom(balance, seed)
    private val config = System.getenv("RR_DESKTOP_TABLE")?.let { Gson().fromJson(it, BoothConfig::class.java) }
    private val recordSeats = config?.seats?.toMutableList()
    private val startedAt = System.currentTimeMillis()
    private val ids = config?.seats?.map { it.playerId } ?: classes.indices.map { "seat-$it" }
    private val bots = classes.mapIndexed { slot, cls ->
        if (if(hosted) slot !in config?.botSlots.orEmpty() else slot==0) null else BotPlayer(balance, BotSkill.GOOD, cls, seed xor slot.toLong())
    }
    private val wire = RaidWire(room, balance, ids, ::send, ::events)
    private var finished = false
    private var lastState = -100L

    init {
        classes.forEachIndexed { slot, cls ->
            require(room.addPlayer(ids[slot], cls, 0))
            send(slot, Envelope(welcome = Welcome(slot = slot, player_count = classes.size)), 0)
        }
        config?.let {
            it.votes.orEmpty().forEachIndexed { slot, vote->com.ditto.runeraid.rules.Difficulty.entries.firstOrNull { d->d.name.equals(vote,true) }?.let { d->room.vote(ids[slot],d) } }
            if(it.difficulty!="vote") room.setHostDifficulty(com.ditto.runeraid.rules.Difficulty.valueOf(it.difficulty.uppercase()))
            if (it.office) room.requestDittoOffice()
        }
        room.startRoom(0)
        broadcast(wire.phase(), 0)
    }

    private fun send(slot: Int, message: Envelope, now: Long) {
        val addressed = if (message.phase != null && config != null) message.copy(slot = slot, phase = message.phase!!.copy(run_id = config.runId)) else message.copy(slot = slot)
        if (bots[slot] == null || (config!=null && slot==0)) emit(addressed)
        bots[slot]?.onMessage(Envelope.ADAPTER.encode(addressed), now)
    }

    private fun broadcast(message: Envelope, now: Long) = ids.indices.forEach { send(it, message, now) }

    private fun events(now: Long) {
        for (event in room.drainEvents()) when (event) {
            is RaidEvent.MonsterAttack -> hurt(event,now,0)
            is RaidEvent.AbilityLanded -> event.hits.forEach { hurt(it,now,event.abilityWireId) }
            is RaidEvent.Healed -> {
                val from=ids.indexOf(event.fromId);val to=ids.indexOf(event.toId)
                val quality=event.quality?.let { CatchQuality.valueOf("CATCH_QUALITY_"+it.name) } ?: CatchQuality.CATCH_QUALITY_UNSPECIFIED
                setOf(from,to).filter { it>=0 }.forEach { send(it,Envelope(healed=Healed(from_slot=from,to_slot=to,amount=event.amount,quality=quality)),now) }
            }
            is RaidEvent.LootClaimed -> {
                val player=runCatching { okio.ByteString.of(*java.util.HexFormat.of().parseHex(event.playerId)) }.getOrElse { okio.ByteString.of(*event.playerId.toByteArray()) }
                broadcast(Envelope(item_awarded=ItemAwarded(item_id=event.lootId,item_type=event.itemWireId,player_id=player)),now)
            }
            is RaidEvent.ResultsUpdated -> room.results(now)?.let { broadcast(Envelope(room_results = wire.roomResults(it)), now) }
            is RaidEvent.AbilityTelegraph -> wire.targeted(event, now)
            is RaidEvent.CatchPrompt -> send(ids.indexOf(event.toId), Envelope(catch_prompt = CatchPrompt(catch_id = event.catchId,
                kind = CatchKind.CATCH_KIND_HEAL, from_slot = ids.indexOf(event.fromId), window_ms = event.windowMs.toInt())), now)
            else -> Unit
        }
    }

    private fun hurt(ev: RaidEvent.MonsterAttack,now: Long,ability: Int) {
        val slot=ids.indexOf(ev.targetId)
        if(slot>=0) send(slot,Envelope(hurt=Hurt(monster_index=ev.monsterIndex,damage=ev.damage,blocked=ev.blocked,dodged=ev.dodged,
            guard_slot=ids.indexOf(ev.guardId)+1,knocked_down=ev.knockedDown,ability=ability)),now)
    }

    fun update(now: Long, messages: List<Envelope>) {
        if (finished) return
        for (message in messages) {
            if (message.phase?.phase == Phase.PHASE_RESULTS && config != null) room.end()
            else if (message.hello != null && recordSeats != null) {
                val seat = recordSeats[message.slot]
                val hello = message.hello!!
                if (hello.bot_mode) recordSeats[message.slot] = seat.copy(isBot = true, codeHash = null)
                else if (!seat.isBot && hello.hero_id == seat.heroId && hello.code_hash.isNotEmpty())
                    recordSeats[message.slot] = seat.copy(codeHash = hello.code_hash)
            }
            else if(message.state!=null && config!=null) room.setAway(ids[message.slot],message.state!!.heroes.first().away,now)
            else wire.handle(message.slot, Envelope.ADAPTER.encode(message), now)
        }
        bots.forEachIndexed { slot, bot -> bot?.tick(now)?.forEach { wire.handle(slot, it.bytes, now) } }
        if (room.tick(now)) broadcast(wire.phase(), now)
        events(now)
        if (now - lastState >= 100) {
            wire.sendStates(now)
            lastState = now
        }
        if (room.lost || room.won || room.ended) {
            config?.let { c ->
                val record = RunRecords.fromRoom(room, now, c.runId, startedAt, System.currentTimeMillis(),
                    c.hostCode, c.tableLabel.orEmpty(), c.eventName, requireNotNull(recordSeats))
                if (record != null) {
                    val directory = Path.of(c.directory)
                    Files.createDirectories(directory)
                    val pending = Files.createTempFile(directory, c.runId, ".partial")
                    Files.writeString(pending, Gson().toJson(RecordDocs.runWriteDocument(record)))
                    Files.move(pending, directory.resolve(c.runId + ".json"), StandardCopyOption.ATOMIC_MOVE)
                }
            }
            broadcast(Envelope(phase = PhaseChange(phase = Phase.PHASE_RESULTS, score = room.score,
                room_count = room.roomCount, rooms_cleared = room.roomsCleared,
                outcome = if (room.won) RaidOutcome.RAID_OUTCOME_VICTORY else if (room.lost) RaidOutcome.RAID_OUTCOME_DEFEAT else RaidOutcome.RAID_OUTCOME_ENDED)), now)
            finished = true
        }
    }
}
