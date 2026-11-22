package com.ditto.runeraid.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The animated monster's decoded sheets (MonsterAnimationArt.kt): shared while any tile holds them, released when the
 * last one goes, even when a tile goes away (fold, leaving the room, reconnect) while the first decode is running.
 */
class SharedDecodesTest {
    private class Sheets(val name: String)

    /** Release timers that run when told to (the app's are 5 s on the main looper). */
    private val timers = mutableListOf<() -> Unit>()
    private val recycled = mutableListOf<Sheets>()
    private val shared = SharedDecodes<Sheets>(recycle = { recycled += it }, schedule = { timers += it })

    private fun runTimers() { val t = timers.toList(); timers.clear(); t.forEach { it() } }

    @Test
    fun aTileThatGoesAwayDuringTheFirstDecodeStillReleasesAndTheSheetsAreRecycled() = runBlocking {
        val decodeStarted = CompletableDeferred<Unit>()
        val finishDecode = CompletableDeferred<Unit>()
        val decoded = Sheets("adam")
        var shown: Sheets? = null
        val tile = launch {
            shared.hold(362, decode = { decodeStarted.complete(Unit); finishDecode.await(); decoded }) { shown = it }
        }
        decodeStarted.await()
        assertEquals(1, shared.users(362))
        tile.cancel()          // a fold: the composable leaves while the decode runs
        finishDecode.complete(Unit)
        tile.join()
        assertNull(shown)      // never shown on a tile that's gone
        assertEquals(0, shared.users(362))
        runTimers()
        assertEquals(listOf(decoded), recycled)
        assertNull(shared.loaded(362))
    }

    @Test
    fun twoTilesShareOneDecodeAndTheLastOneOutReleasesIt() = runBlocking {
        var decodes = 0
        val a = async(start = CoroutineStart.UNDISPATCHED) { shared.acquire(362) { decodes++; Sheets("adam") } }
        val first = a.await()
        val second = shared.acquire(362) { decodes++; Sheets("again") }
        assertSame(first, second)
        assertEquals(1, decodes)
        assertEquals(2, shared.users(362))
        shared.release(362); runTimers()
        assertTrue(recycled.isEmpty())   // one tile still shows them
        shared.release(362); runTimers()
        assertEquals(listOf(first!!), recycled)
    }

    @Test
    fun aTileThatComesBackBeforeTheTimerKeepsTheSheets() = runBlocking {
        val first = shared.acquire(362) { Sheets("adam") }
        shared.release(362)                       // a fold: the old tile goes...
        val again = shared.acquire(362) { Sheets("again") } // ...and the new one takes them before the timer
        runTimers()
        assertSame(first, again)
        assertTrue(recycled.isEmpty())
        assertEquals(1, shared.users(362))
        yield()
    }

    @Test
    fun aFailedDecodeLeavesNothingHeld() = runBlocking {
        var shown: Sheets? = Sheets("placeholder")
        val tile = launch { shared.hold(362, decode = { null }) { shown = it } }
        yield()
        assertNull(shown)
        tile.cancel(); tile.join()
        runTimers()
        assertEquals(0, shared.users(362))
        assertTrue(recycled.isEmpty())
    }
}
