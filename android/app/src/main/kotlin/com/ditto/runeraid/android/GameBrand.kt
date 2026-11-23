package com.ditto.runeraid.android

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun GameBrand(modifier: Modifier = Modifier) {
    val emblem = remember { Portraits.branding("emblem") }
    val wordmark = remember { Portraits.branding("wordmark-stacked") }
    Row(modifier.clearAndSetSemantics { contentDescription = "Kinbrava Mesh" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        emblem?.let { Image(it, null, Modifier.size(30.dp, 36.dp), filterQuality = FilterQuality.None) }
        wordmark?.let { Image(it, null, Modifier.size(100.dp, 36.dp), filterQuality = FilterQuality.None) }
    }
}

@Composable
fun DittoCredit() {
    val logo = remember { Portraits.branding("ditto-white") }
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "Build with Ditto" },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Text("Build with", style = MaterialTheme.typography.bodySmall, fontSize = 14.sp, color = Color.White)
        logo?.let { Image(it, null, Modifier.size(66.dp, 18.dp)) }
    }
}
