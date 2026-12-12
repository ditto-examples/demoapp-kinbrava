package com.ditto.runeraid.desktop

import com.ditto.runeraid.bot.BotPlayer
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.rules.Balance
import kotlin.random.Random

/** A desktop player in demo mode uses the same Raid policy as a phone. */
internal class DesktopBot(heroClass: String) {
    private val raid = BotPlayer(Balance.default, BotSkill.GOOD, heroClass, Random.nextLong())
    fun update(now: Long, messages: List<Envelope>) {
        for (message in messages) raid.onMessage(Envelope.ADAPTER.encode(message), now)
        raid.tick(now).forEach { emit(Envelope.ADAPTER.decode(it.bytes)) }
    }
}
