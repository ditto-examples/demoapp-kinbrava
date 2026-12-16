package com.ditto.runeraid.rules

object PlayerNames {
    const val MAX_LENGTH = 12
    fun clean(raw: String): String = rule("cleanName", "raw" arg raw)
    fun problem(name: String): String? = rule("nameProblem", "raw" arg name)
}
