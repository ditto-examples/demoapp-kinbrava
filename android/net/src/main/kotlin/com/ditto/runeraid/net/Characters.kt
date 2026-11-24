package com.ditto.runeraid.net

import android.content.Context
import com.ditto.kotlin.serialization.DittoJsonSerializable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * What a player puts in Ditto presence peer metadata: small and non-sensitive (~90 bytes).
 * Keys (same on Swift): name, class, portrait, code (this install's device code), at (a [Place]).
 */
data class PlayerMetadata(
    val name: String,
    val classId: String,
    val portraitId: Int,
    val code: String = "",
    val at: String = Place.MENU,
) {
    /** The exact map published with setPeerMetadata. `name` is always present (hosts read it). */
    fun toMap(): Map<String, Any> = mapOf("name" to name, "class" to classId, "portrait" to portraitId, "code" to code, "at" to at)

    /** Where a player is, in presence metadata `at`. */
    object Place {
        /** Everything else: the intro/join screen, the Arena match list. */
        const val MENU = "menu"
        /** Joined a Raid table (TableClient connected), no room started yet. */
        const val LOBBY = "lobby"
        /** In a Raid room. */
        const val RAID = "raid"
        /** Arena, past the match list (waiting, connecting, countdown, live, finished). */
        const val ARENA = "arena"
        val all = setOf(MENU, LOBBY, RAID, ARENA)
    }

    companion object {
        /** The hero name from a peer's metadata, if it set one. */
        fun name(metadata: DittoJsonSerializable.ObjectValue): String? =
            if ("name" in metadata.keys) metadata["name"].stringOrNull?.takeIf { it.isNotEmpty() } else null
    }
}

/** One of the player's saved heroes. */
data class HeroCharacter(val id: String = UUID.randomUUID().toString(), val name: String, val classId: String, val portraitId: Int)

/**
 * The player's heroes, kept on this device. One is selected; that hero's name, class and
 * portrait are what the table and the mesh see. The Kotlin twin of RRNet's CharacterRoster.
 */
class CharacterRoster(context: Context) {
    data class State(val characters: List<HeroCharacter> = emptyList(), val selectedId: String? = null) {
        val selected: HeroCharacter? get() = characters.firstOrNull { it.id == selectedId }
    }

    private val prefs = context.getSharedPreferences("runeraid", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Called whenever the selected hero changes or is edited (wired by the app). */
    var onSelect: ((HeroCharacter) -> Unit)? = null

    private fun load(): State {
        val list = try {
            val arr = JSONArray(prefs.getString("characters", "[]"))
            List(arr.length()) { i ->
                arr.getJSONObject(i).let { HeroCharacter(it.getString("id"), it.getString("name"), it.getString("classId"), it.getInt("portraitId")) }
            }
        } catch (_: Throwable) {
            emptyList()
        }
        val selected = prefs.getString("selectedCharacter", null)?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
        return State(list, selected)
    }

    private fun persist(s: State) {
        val arr = JSONArray()
        s.characters.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("classId", it.classId).put("portraitId", it.portraitId)) }
        prefs.edit().putString("characters", arr.toString()).putString("selectedCharacter", s.selectedId).apply()
    }

    fun select(id: String) {
        val hero = _state.value.characters.firstOrNull { it.id == id } ?: return
        val s = _state.value.copy(selectedId = id)
        _state.value = s
        persist(s)
        onSelect?.invoke(hero)
    }

    /** Adds a new hero or updates an existing one (same id), and selects it. */
    fun save(hero: HeroCharacter) {
        val list = _state.value.characters.let { l -> if (l.any { it.id == hero.id }) l.map { if (it.id == hero.id) hero else it } else l + hero }
        _state.value = State(list, hero.id)
        persist(_state.value)
        onSelect?.invoke(hero)
    }

    fun delete(id: String) {
        val list = _state.value.characters.filter { it.id != id }
        val selected = _state.value.selectedId.takeIf { it != id } ?: list.firstOrNull()?.id
        _state.value = State(list, selected)
        persist(_state.value)
        _state.value.selected?.let { onSelect?.invoke(it) }
    }

    /** Called after [removeAll] (wired by the app: presence metadata goes back to the device code only). */
    var onClear: (() -> Unit)? = null

    /**
     * CLEAR PLAYERS FROM DEVICE: every hero and the selection go (memory and SharedPreferences, with bot mode
     * and the past claim codes: [PlayerReset]).
     */
    fun removeAll() {
        _state.value = State()
        PlayerReset.clearSaved(PrefsStore(prefs))
        onClear?.invoke()
    }

    /**
     * Re-announce the selected hero (at launch). Debug (`--es hero`, `--es classId`): selects the hero named [hero] (of
     * [classId] when given), or creates it ([HeroSwitch], the rule and its tests).
     */
    fun announce(hero: String? = null, classId: String? = null, portraitId: Int = 1) {
        // A selected saved hero is for this launch only (switches are never saved); a created one is saved.
        HeroSwitch.apply(_state.value.characters, hero, classId) { n, c -> HeroCharacter(name = n, classId = c, portraitId = portraitId) }?.let {
            _state.value = State(it.characters, it.selectedId)
            if (it.save) persist(_state.value)
        }
        _state.value.selected?.let { onSelect?.invoke(it) }
    }
}
