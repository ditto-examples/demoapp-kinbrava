package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.*
import com.ditto.runeraid.rules.*
import org.json.JSONObject

/** The two lines inside the fight's message frame, in the same priority order as the SwiftUI card. */
internal object CocosRaidMessage {
    private const val GOLD = 0xFFD75E
    private const val WARN = 0xFF9354
    private const val BLOOD = 0xFF615A
    private const val ICE = 0x73C7FF
    private const val OK = 0x80DA8C

    private fun line(kind: String, text: String, tint: Int) =
        JSONObject().put("kind", kind).put("text", text).put("tint", tint)

    fun rows(s: TableUiState, balance: Balance, selected: String?, dropHint: String? = null,
             playerName: (Int) -> String): List<JSONObject> {
        val raid = s.raid
        val warning = raid?.telegraph?.let { monster ->
            balance.ability(monster.ability)?.let { ability ->
                val target = monster.abilityTarget
                val hitMe = target != null && target == s.mySlot
                val title = ability.name.uppercase() + when {
                    ability.kind == AbilityKind.HEAL -> " · IT HEALS"
                    ability.kind == AbilityKind.SLAM -> " · EVERYONE"
                    hitMe -> " ON YOU"
                    else -> " ON " + (target?.let(playerName)?.uppercase() ?: "A HERO")
                }
                val counters = AbilityText.counters(ability)
                val incoming = s.lastTargeted?.takeIf { it.monsterIndex == monster.index && it.damage > 0 }
                val details = if (hitMe || ability.kind != AbilityKind.CHARGE)
                    counters + (incoming?.let { " · -${NumberText.grouped(it.damage)} HP" } ?: "") else ""
                val tint = when {
                    monster.frozen -> ICE
                    ability.kind == AbilityKind.HEAL -> OK
                    ability.signature -> GOLD
                    else -> WARN
                }
                val used = !raid.interruptReady || s.interruptPending
                line("warning", title, tint).put("detail", details).put("counters", counters)
                    .put("left", monster.abilityMs).put("windup", monster.abilityWindupMs)
                    .put("frozen", monster.frozen).put("used", used)
                    .put("action", if (!used && s.me?.down == false) "interrupt/${monster.index}" else "")
            }
        }
        val heal = s.pendingCatch?.let { pending ->
            line("catch", "HEAL FROM ${playerName(pending.fromSlot).uppercase()}", OK)
                .put("action", "catch/${pending.catchId}").put("hint", CardText.healCatch(balance.heal))
                .put("at", pending.receivedAtMs).put("duration", pending.windowMs)
        }
        val held = selected?.split('/')?.getOrNull(1)?.toIntOrNull()
        val card = held?.takeIf { selected?.startsWith("card/") == true }?.let(balance::cardByWireId)
        val potion = if (selected?.startsWith("potion/") == true) balance.loot.find { it.wireId == held } else null
        val me = s.me
        val status = when {
            raid?.cleared == true -> line("other", "ROOM CLEARED", OK)
            me?.life == HeroLife.DEAD -> line("other", "YOU DIED · YOUR PARTY FIGHTS ON", BLOOD)
            me?.life == HeroLife.UNCONSCIOUS -> line("other",
                "YOU'RE DOWN · ${roomClockSeconds(me.downMs)} S FOR A TEAMMATE TO SAVE YOU", BLOOD)
            dropHint != null && selected == null -> line("other", dropHint, WARN)
            card != null -> line("other", "${card.name}: tap ${CardText.targetHint(card)}", GOLD)
            potion != null -> line("other", "${potion.name}: tap a party card or YOU", GOLD)
            else -> when (val latest = FeedbackLine.latest(s.lastHurt, s.lastResult)) {
                is FeedbackLine.Line.Cast -> latest.feedback.let {
                    line("other", it.text, if (it.combo) ICE else if (it.good) GOLD else WARN)
                }
                is FeedbackLine.Line.Hurt -> latest.feedback.let { line("other", it.text, if (it.protected) GOLD else WARN) }
                null -> null
            }
        }
        return fightMessageRows(warning != null, heal != null, status != null).map { role ->
            when (role) {
                FightMessageRow.WARNING -> requireNotNull(warning)
                FightMessageRow.HEAL_CATCH -> requireNotNull(heal)
                FightMessageRow.OTHER -> requireNotNull(status)
            }
        }.ifEmpty { listOf(line("idle", FightHint.IDLE, 0xBAADD1)) }
    }
}
