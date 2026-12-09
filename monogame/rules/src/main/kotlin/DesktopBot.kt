package com.ditto.runeraid.desktop

import com.ditto.runeraid.bot.BotPlayer
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.TourneyCast
import com.ditto.runeraid.rules.ArenaBot
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaRoomView
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import kotlin.random.Random

/** A desktop player in demo mode uses the same Raid and Arena policies as a phone. */
internal class DesktopBot(heroClass: String) {
    private val raid = BotPlayer(Balance.default, BotSkill.GOOD, heroClass, Random.nextLong())
    private val arena = ArenaBot(Balance.default)
    private var nextCast = 0L
    private var castId = 0L

    fun update(now: Long, messages: List<Envelope>) {
        for (message in messages) {
            val state = message.tourney_state
            if (state == null) {
                raid.onMessage(Envelope.ADAPTER.encode(message), now)
                continue
            }
            val slot = message.slot
            if (now < nextCast || state.hand.isEmpty() || slot !in state.heroes.indices) continue
            val heroes = state.heroes.sortedBy { it.slot }.map { h ->
                ArenaHeroView(h.hp, h.max_hp, if (h.slot == slot) state.power_milli else 0,
                    if (h.slot == slot) state.hand else emptyList(),
                    Element.entries.firstOrNull { it.name.equals(h.weakness, true) } ?: Element.PHYSICAL,
                    h.glowing, h.knocked_out, h.shielded, h.reflecting, h.poisoned, h.marked, h.guarded)
            }
            val view = ArenaRoomView(heroes, state.ms_left.toLong(), null)
            val card = arena.pick(view, slot) ?: continue
            val target = arena.target(view, slot, card) ?: continue
            emit(Envelope(slot = slot, tourney_cast = TourneyCast(cast_id = ++castId, card_id = card, target_slot = target)))
            nextCast = now + 1500
        }
        raid.tick(now).forEach { emit(Envelope.ADAPTER.decode(it.bytes)) }
    }
}
