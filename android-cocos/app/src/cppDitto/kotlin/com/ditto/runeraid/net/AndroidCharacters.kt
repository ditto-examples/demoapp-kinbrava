package com.ditto.runeraid.net

import android.content.Context
import org.json.JSONObject

/** The hero name from a peer's metadata, if it set one. */
fun PlayerMetadata.Companion.name(metadata: JSONObject?): String? =
    metadata?.optString("name")?.takeIf { it.isNotEmpty() }

fun CharacterRoster(context: Context): CharacterRoster =
    CharacterRoster(PrefsStore(context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)))
