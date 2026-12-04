package com.ditto.runeraid.net

import android.content.Context
import com.ditto.kotlin.serialization.DittoJsonSerializable

/** The hero name from a peer's metadata, if it set one. */
fun PlayerMetadata.Companion.name(metadata: DittoJsonSerializable.ObjectValue): String? =
    if ("name" in metadata.keys) metadata["name"].stringOrNull?.takeIf { it.isNotEmpty() } else null

fun CharacterRoster(context: Context): CharacterRoster =
    CharacterRoster(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)))
