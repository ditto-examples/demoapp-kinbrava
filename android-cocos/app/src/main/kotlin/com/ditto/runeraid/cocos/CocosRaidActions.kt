package com.ditto.runeraid.cocos

import android.os.SystemClock
import com.ditto.runeraid.net.*
import com.ditto.runeraid.rules.*

/** Validates the gesture against the latest hand, targets and room before invoking the shared client. */
internal class CocosRaidActions(private val table: TableClient) {
    var selected: String? = null
        private set
    var watching = false
        private set
    private var context = ""

    fun sync(s: TableUiState) {
        val key = CocosRaidScreen.context(s)
        if (key != context) {
            if (selected != null || context.endsWith("/fight/")) table.endAim()
            selected = null
            watching = false
            context = key
        }
        if (s.me?.life != HeroLife.DEAD) watching = false
        val pick = selected ?: return
        val raid = s.raid
        if (s.me?.down != false || raid == null || !raid.hasItemOrCard(pick)) selected = null
    }

    fun handle(action: String) {
        val s = table.state.value
        sync(s)
        if (s.mySlot == null || !action.startsWith(context)) return
        val args = action.removePrefix(context).split('/')
        val verb = args[0]
        val id = args.getOrNull(1)?.toIntOrNull()
        when (verb) {
            "leave" -> if (!s.inRaid || s.results != null || s.me?.life == HeroLife.DEAD) table.leave()
            "watch" -> if (s.inRaid && s.me?.life == HeroLife.DEAD) watching = true
            "vote" -> if (!s.inRaid && s.results == null && !s.difficultySetByHost) {
                Difficulty.entries.find { it.name == args.getOrNull(1) }?.let(table::voteDifficulty)
            }
            "continue" -> if (s.canContinue && id != null && s.roomResults?.roomIndex == id) table.continueRoom(id)
            "loot" -> if (s.betweenRooms && s.me?.down == false && id != null &&
                s.raid?.loot?.any { it.lootId == id && !it.claimed } == true &&
                (s.raid?.belt?.size ?: 0) < table.balance.raid.beltSlots) table.claimLoot(id)
            "catch" -> s.pendingCatch?.takeIf { it.catchId == id }?.let { p ->
                val (success, accuracy) = HealCatchGrade.answer(HealCatchGrade.progress(p, SystemClock.elapsedRealtime()))
                table.answerCatch(success, accuracy)
            }
            "endAim" -> table.endAim()
            else -> if (s.inRaid && !s.betweenRooms && s.roomResults == null && s.me?.down == false)
                fight(s, verb, id, args)
        }
    }

    private fun fight(s: TableUiState, verb: String, id: Int?, args: List<String>) {
        val raid = s.raid ?: return
        when (verb) {
            "aim" -> if (id in raid.hand && id != null) {
                val x = args.getOrNull(2)?.toFloatOrNull() ?: return
                val y = args.getOrNull(3)?.toFloatOrNull() ?: return
                table.aim(x, y, id)
            }
            "interrupt" -> if (id != null && raid.interruptReady && !s.interruptPending && raid.telegraph?.index == id) table.interrupt(id)
            "card", "potion" -> {
                val key = args.joinToString("/")
                if (!raid.hasItemOrCard(key)) return
                selected = key.takeUnless { it == selected }
            }
            "hero" -> selected?.let { play(s, it, verb, id) }
            "monster" -> selected?.let { pick ->
                val wire = pick.removePrefix("card/").toIntOrNull()
                if (wire != null && table.balance.cardByWireId(wire)?.isAttack == true) play(s, pick, verb, id)
            }
            "drop" -> {
                table.endAim()
                if (args.size >= 5) play(s, args.subList(1, args.size - 2).joinToString("/"),
                    args[args.lastIndex - 1], args.last().toIntOrNull())
            }
        }
    }

    private fun play(s: TableUiState, source: String, target: String, id: Int?) {
        when (val play = resolveRaidPlay(table.balance, s, source, target, id)) {
            is RaidPlay.Cast -> table.cast(play.card, monster = play.monster, heroSlot = play.hero)
            is RaidPlay.Potion -> table.useItem(play.wire, play.hero)
            RaidPlay.ChooseAlly -> { selected = source; return }
            null -> return
        }
        selected = null
    }
}

internal sealed interface RaidPlay {
    data class Cast(val card: CardDef, val monster: Int? = null, val hero: Int? = null) : RaidPlay
    data class Potion(val wire: Int, val hero: Int) : RaidPlay
    data object ChooseAlly : RaidPlay
}

private fun RaidView.hasItemOrCard(source: String): Boolean {
    val parts = source.split('/')
    val wire = parts.getOrNull(1)?.toIntOrNull() ?: return false
    return when (parts.first()) {
        "card" -> parts.size == 2 && wire in hand
        "potion" -> when (parts.size) {
            2 -> wire in belt
            3 -> parts[2].toIntOrNull()?.let(belt::getOrNull) == wire
            else -> false
        }
        else -> false
    }
}

internal val CardTarget.fightTarget get() = when (this) {
    CardTarget.MONSTER -> "monster"
    CardTarget.CASTER -> "self"
    CardTarget.ALLY -> "ally"
    CardTarget.ALLY_OR_SELF -> "allyOrSelf"
}

/** Translate the player's tap or release into a client command. The host settles every cast. */
internal fun resolveRaidPlay(balance: Balance, s: TableUiState, source: String, target: String, id: Int?): RaidPlay? {
    if (!s.inRaid || s.betweenRooms || s.roomResults != null || s.me?.down != false) return null
    val raid = s.raid ?: return null
    if (!raid.hasItemOrCard(source)) return null
    val wire = source.split('/')[1].toInt()
    val hero = raid.heroes.find { it.slot == id && target == "hero" }
    if (source.startsWith("potion/")) {
        return if (hero != null && hero.life != HeroLife.DEAD) RaidPlay.Potion(wire, hero.slot) else null
    }
    val card = balance.cardByWireId(wire) ?: return null
    val balanceTarget = card.target.fightTarget
    fun accepts(h: HeroView) = FightDrop.heroAccepts(balanceTarget, h.slot == s.mySlot, h.life == HeroLife.UP,
        h.life == HeroLife.UNCONSCIOUS, card.revive, card.healCatch)
    if (target == "hero") return hero?.takeIf(::accepts)?.let { RaidPlay.Cast(card, hero = it.slot.takeUnless { slot -> slot == s.mySlot }) }
    if (target != "monster" && target != "release") return null
    val living = raid.monsters.filter { it.alive }
    val monster = living.find { it.index == id }
    if (target == "monster" && monster == null) return null
    if (card.isAttack) {
        val aim = monster ?: living.firstOrNull() ?: return null
        return RaidPlay.Cast(card, monster = aim.index.takeUnless { card.targetsAll })
    }
    if (FightDrop.selfLegal(balanceTarget)) return RaidPlay.Cast(card)
    val mates = s.teammates.filter(::accepts)
    return when (mates.size) {
        0 -> null
        1 -> RaidPlay.Cast(card, hero = mates.single().slot)
        else -> RaidPlay.ChooseAlly
    }
}
