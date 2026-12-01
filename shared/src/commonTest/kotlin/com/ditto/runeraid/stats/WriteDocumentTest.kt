package com.ditto.runeraid.stats

import com.ditto.runeraid.rules.ArenaResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The written form of the records keeps every optional field, as null when it has no value, so a re-sent
 * `ON ID CONFLICT DO UPDATE` (a per-key MAP merge) can never keep an older write's event name or code hash.
 */
class WriteDocumentTest {
    @Test
    fun aRunsWriteDocumentHasEveryRowsCodeHashAndTheEvent() {
        val r = F.run("r1", listOf(F.row("a"), F.row("b", bot = true)), event = null)
        assertFalse("eventName" in RecordDocs.runDocument(r), "the compact form leaves it out")
        val w = RecordDocs.runWriteDocument(r)
        assertTrue("eventName" in w)
        assertNull(w["eventName"])
        @Suppress("UNCHECKED_CAST")
        val players = w["players"] as Map<String, Map<String, Any?>>
        assertEquals("hash-a", players["a"]?.get("codeHash"))
        assertTrue(players["b"]!!.containsKey("codeHash"), "a bot row writes its no-code as null")
        assertNull(players["b"]!!["codeHash"])
        assertEquals(RecordDocs.runDocument(r).keys + "eventName", w.keys)
    }

    @Test
    fun anArenaWriteDocumentHasTheEventAndCodeHash() {
        val r = F.arena("m1", F.side("a"), F.side("b"), ArenaResult.WIN).copy(codeHash = null)
        val w = RecordDocs.arenaWriteDocument(r)
        assertTrue("codeHash" in w && "eventName" in w)
        assertNull(w["codeHash"])
        assertTrue("selfBot" in w, "a record from before the field is written with an explicit null")
        assertNull(w["selfBot"])
        assertEquals(true, RecordDocs.arenaWriteDocument(r.copy(selfBot = true))["selfBot"])
        assertEquals(false, RecordDocs.arenaWriteDocument(r.copy(selfBot = false))["selfBot"])
    }
}
