package com.ditto.runeraid.desktop

import com.ditto.runeraid.proto.*
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

// Stdio is private to the launched game process. Each line carries one existing protobuf Envelope.
internal fun emit(message: Envelope) {
    println(Base64.getEncoder().encodeToString(Envelope.ADAPTER.encode(message)))
}

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("events"))) { EventRules.serve(); return }
    val classes = args.drop(1)
    require(classes.size in 1..4)
    val inbox = LinkedBlockingQueue<Envelope>(256)
    val reading = thread(isDaemon = true, name = "game-input") {
        System.`in`.bufferedReader().useLines { lines -> lines.forEach {
            inbox.put(Envelope.ADAPTER.decode(Base64.getDecoder().decode(it)))
        } }
    }
    val update = when (args.first()) {
        "player-bot" -> DesktopBot(classes.single())::update
        "raid", "table" -> DesktopRaid(classes, args.first() == "table")::update
        else -> error("Unknown game mode")
    }
    val start = System.nanoTime()
    val messages = mutableListOf<Envelope>()
    while (reading.isAlive) {
        inbox.drainTo(messages)
        update((System.nanoTime() - start) / 1_000_000, messages)
        messages.clear()
        Thread.sleep(50)
    }
}
