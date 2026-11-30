package com.ditto.runeraid.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The room background panel (RoomBackdropView): the image on screen stays held until the next room's has arrived, so a
 * slow decode (> the 5 s release delay) can never leave the panel drawing a recycled bitmap.
 */
class HoldHandoffTest {
    private val released = mutableListOf<String>()
    private val handoff = HoldHandoff<String>(release = { released += it })

    @Test
    fun theShownHoldIsKeptUntilTheNextImageArrives() {
        handoff.start("room1"); handoff.arrived("room1")
        handoff.start("room2")
        assertTrue(released.isEmpty())          // room 1 still drawn while room 2 decodes
        handoff.arrived("room2")
        assertEquals(listOf("room1"), released) // room 1 let go only once room 2 is on screen
    }

    @Test
    fun aRoomSkippedBeforeItsImageArrivedIsLetGoAndTheShownOneKept() {
        handoff.start("room1"); handoff.arrived("room1")
        handoff.start("room2")
        handoff.start("room3")
        assertEquals(listOf("room2"), released)
        handoff.arrived("room2")                // a late arrival of a superseded hold changes nothing
        assertEquals(listOf("room2"), released)
        handoff.arrived("room3")
        assertEquals(listOf("room2", "room1"), released)
    }

    @Test
    fun clearAndDisposeLetEverythingGo() {
        handoff.start("room1"); handoff.arrived("room1")
        handoff.start("room2")
        handoff.clear()
        assertEquals(setOf("room1", "room2"), released.toSet())
        handoff.clear()
        assertEquals(2, released.size)          // never released twice
    }
}
