package com.ditto.runeraid.android

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Regression test for the stale card picture found on hardware (2026-11-21): a hand slot gets a new card after each cast,
 * and the slot kept drawing the previous card's picture under the new card's name, because only the loader was keyed by
 * the card, not the picture's state. A headless Compose runtime (no UI) runs [rememberCardPicture] through a card change.
 */
class CardPictureTest {
    /** Composition needs an applier; these tests make no nodes. */
    private class NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    /** Shows card [first] in a slot, then [then], and returns the picture shown before and after the change. */
    private fun run(first: String, then: String, loadedNow: (String) -> String?, load: suspend (String) -> String?): Pair<String?, String?> = runBlocking {
        val clock = BroadcastFrameClock()
        withContext(clock) {
            val recomposer = Recomposer(coroutineContext)
            val job = launch { recomposer.runRecomposeAndApplyChanges() }
            val composition = Composition(NoNodes(), recomposer)
            var cardId by mutableStateOf(first)
            var shown: String? = null
            composition.setContent { shown = rememberCardPicture(cardId, loadedNow, load) }
            repeat(5) { Snapshot.sendApplyNotifications(); clock.sendFrame(0L); yield() }
            val before = shown
            cardId = then
            Snapshot.sendApplyNotifications()
            repeat(10) { Snapshot.sendApplyNotifications(); clock.sendFrame(0L); yield() }
            val after = shown
            composition.dispose()
            recomposer.cancel()
            job.cancel()
            before to after
        }
    }

    @Test
    fun aNewCardInTheSlotShowsItsOwnDecodedPicture() {
        val (before, after) = run("cleave", "fireball", loadedNow = { "picture of $it" }, load = { "loaded $it" })
        assertEquals("picture of cleave", before)
        assertEquals("picture of fireball", after)
    }

    @Test
    fun aNewCardWhosePictureIsStillDecodingShowsItWhenReady() {
        val (before, after) = run("cleave", "fireball", loadedNow = { if (it == "cleave") "picture of cleave" else null }, load = { "loaded $it" })
        assertEquals("picture of cleave", before)
        assertEquals("loaded fireball", after)
    }
}
