package com.ditto.runeraid.cocos

import kotlin.test.Test
import kotlin.test.assertEquals

class CocosMeshScreenTest {
    // Swift MeshGraphScene.updateLines: parallel transports shift both ends sideways, 10 apart from the middle.
    @Test
    fun parallelLinksAreOffsetLikeTheAppleViewer() {
        assertEquals(listOf(0.0), (0 until 1).map { CocosMeshScreen.parallelOffset(it, 1) })
        assertEquals(listOf(10.0, -10.0), (0 until 2).map { CocosMeshScreen.parallelOffset(it, 2) })
        assertEquals(listOf(10.0, 0.0, -10.0), (0 until 3).map { CocosMeshScreen.parallelOffset(it, 3) })
    }
}
