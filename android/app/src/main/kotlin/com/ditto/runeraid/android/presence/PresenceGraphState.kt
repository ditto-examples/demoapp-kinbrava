package com.ditto.runeraid.android.presence

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Offset
import com.ditto.runeraid.net.GRAPH_MAX_SCALE
import com.ditto.runeraid.net.GRAPH_MIN_SCALE

/** Camera transform for pan/zoom (read inside drawBehind only). */
@Stable
data class Transform(val offset: Offset, val scale: Float) {
    companion object {
        val Identity: Transform = Transform(Offset.Zero, 1f)
        const val MIN_SCALE: Float = GRAPH_MIN_SCALE
        const val MAX_SCALE: Float = GRAPH_MAX_SCALE
    }
}
