package com.ditto.runeraid.android.presence

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.ditto.runeraid.net.CLOUD_COLOR_ARGB
import com.ditto.runeraid.net.DashKey
import com.ditto.runeraid.net.LinkType
import com.ditto.runeraid.net.connectionColorArgb
import com.ditto.runeraid.net.dashIntervalsDp

internal val CloudColor = Color(CLOUD_COLOR_ARGB)

/** Stroke color for a transport; any cloud edge is purple whatever its nominal type. */
internal fun connectionColor(type: LinkType, isCloud: Boolean): Color = Color(connectionColorArgb(type, isCloud))

/** (type × isCloud) → PathEffect, built once per density so drawBehind allocates nothing. */
@Composable
internal fun rememberDashEffects(): Map<DashKey, PathEffect> {
    val density = LocalDensity.current
    return remember(density) {
        buildMap {
            for (type in LinkType.entries) for (isCloud in listOf(false, true)) {
                val intervals = dashIntervalsDp(type, isCloud)
                val px = FloatArray(intervals.size) { i -> with(density) { intervals[i].dp.toPx() } }
                put(DashKey(type, isCloud), PathEffect.dashPathEffect(px, 0f))
            }
        }
    }
}
