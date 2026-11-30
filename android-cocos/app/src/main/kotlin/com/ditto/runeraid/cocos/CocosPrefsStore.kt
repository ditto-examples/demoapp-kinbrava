package com.ditto.runeraid.cocos

import android.content.Context
import android.content.SharedPreferences
import com.ditto.runeraid.net.KeyValueStore

/** The app's SharedPreferences ("runeraid") as a [KeyValueStore]. */
class CocosPrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(keys: Collection<String>) {
        prefs.edit().apply { keys.forEach { remove(it) } }.apply()
    }

    companion object {
        const val PREFS_NAME = "runeraid"
    }
}
