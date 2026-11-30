package com.ditto.runeraid.net

import android.content.SharedPreferences

/** The app's SharedPreferences as a [KeyValueStore]. */
class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) { prefs.edit().putString(key, value).apply() }
    override fun remove(keys: Collection<String>) { prefs.edit().apply { keys.forEach { remove(it) } }.apply() }
}
