package com.ditto.runeraid.rules

object NumberText {
    fun grouped(n: Int): String = grouped(n.toLong())
    fun grouped(n: Long): String = rule("grouped", "value" arg n)
}
