package com.ditto.runeraid.stats

import com.ditto.runeraid.stats.ClaimCode.TypingState
import kotlin.test.Test
import kotlin.test.assertEquals

/** The host's ENTER CODE field. The same vectors are in the Swift twin's `ClaimTypingTests`. */
class ClaimTypingTest {
    private fun check(input: String, display: String, state: TypingState, rejected: String = "") {
        val t = ClaimCode.typing(input)
        assertEquals(display, t.display, "display of '$input'")
        assertEquals(state, t.state, "state of '$input'")
        assertEquals(rejected, t.rejected, "rejected of '$input'")
    }

    @Test
    fun vectors() {
        check("", "", TypingState.EMPTY)
        check("  ", "", TypingState.EMPTY)
        check("7kq4", "RR-7KQ4", TypingState.PARTIAL)
        check("7KQ42", "RR-7KQ4-2", TypingState.PARTIAL)
        check("7KQ42M9XP", "RR-7KQ4-2M9X-P", TypingState.PARTIAL)
        check("rr-7kq4-2m9x-pa7", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE)
        check("RR7KQ42M9XPA7", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE)
        check("7KQ42M9XPA7", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE)
        check("7KQ4 2M9X PA7", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE)
        check("7KQ42M9XPA8", "RR-7KQ4-2M9X-PA8", TypingState.TYPO)
        check("7KQ42M9XAP7", "RR-7KQ4-2M9X-AP7", TypingState.TYPO)
        check("7KQ4 0O1IL 2M9XPA7", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE, "0O1IL")
        check("7KQ42M9XPA7ZZ", "RR-7KQ4-2M9X-PA7", TypingState.COMPLETE)
        check("RR-RR7K", "RR-RR7K", TypingState.PARTIAL)
        check("RR", "", TypingState.EMPTY)
        check("RRGM", "RR-GM", TypingState.PARTIAL)
        check("RRGMYKV3XVA", "RR-GMYK-V3XV-A", TypingState.PARTIAL)
        check("7k#q4", "RR-7KQ4", TypingState.PARTIAL, "#")
    }

    @Test
    fun everyCompleteDisplayParsesToTheSameCode() {
        repeat(50) {
            val code = ClaimCode.generate()
            val t = ClaimCode.typing(code.lowercase())
            assertEquals(TypingState.COMPLETE, t.state)
            assertEquals(code, t.display)
        }
    }
}

/**
 * Keystroke replay of the ENTER CODE field: each key is appended ("\b" deletes the last character) and the field becomes
 * [ClaimCode.fieldText] of the result, as the screens do. The same vectors are in the Swift twin's `ClaimTypingReplayTests`.
 */
class ClaimTypingReplayTest {
    private fun replay(keys: List<String>): String {
        var field = ""
        for (k in keys) {
            val edited = if (k == "\b") field.dropLast(1) else field + k
            field = ClaimCode.fieldText(edited)
            if (k != keys.last() && "\b" !in keys) {
                // Typed straight through: never a false "typo" before the last key.
                assertEquals(false, ClaimCode.typing(field).state == ClaimCode.TypingState.TYPO, "typo shown early at '$field' (keys $keys)")
            }
        }
        return field
    }

    private fun keys(s: String) = s.map { it.toString() }

    @Test
    fun replayVectors() {
        for ((name, keys) in ReplayVectors.complete) {
            val t = ClaimCode.typing(replay(keys))
            assertEquals(ClaimCode.TypingState.COMPLETE, t.state, name)
            assertEquals("RR-GMYK-V3XV-A63", t.display, name)
        }
        val typo = ClaimCode.typing(replay(keys("RR-GMYK-V3XV-6A3")))
        assertEquals(ClaimCode.TypingState.TYPO, typo.state)
    }
}

/** Shared with the Swift twin (`ClaimTypingReplayTests`): name → keys ("\b" = delete). */
internal object ReplayVectors {
    private fun k(s: String) = s.map { it.toString() }
    val complete: List<Pair<String, List<String>>> = listOf(
        "typed key by key with dashes" to k("RR-GMYK-V3XV-A63"),
        "no dashes" to k("RRGMYKV3XVA63"),
        "lower case" to k("rr-gmyk-v3xv-a63"),
        "spaces" to k("RR GMYK V3XV A63"),
        "no prefix" to k("GMYKV3XVA63"),
        "no prefix, spaces" to k("gmyk v3xv a63"),
        "pasted whole" to listOf("RR-GMYK-V3XV-A63"),
        "pasted without prefix" to listOf("GMYK-V3XV-A63"),
        "edited after a deletion" to k("RR-GMYK-V3XV-A64") + listOf("\b", "3"),
        "deleted back into the prefix" to k("RR-G") + listOf("\b", "\b", "\b", "\b") + k("RR-GMYK-V3XV-A63"),
        "fixed a wrong middle character" to k("RR-GMYK-V3XW") + listOf("\b", "\b") + k("XV-A63"),
    )
}
