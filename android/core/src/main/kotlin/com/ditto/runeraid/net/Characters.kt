package com.ditto.runeraid.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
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
        fun toJsonString(meta: PlayerMetadata?): String = buildJsonObject {
            if (meta != null) {
                put("name", meta.name)
                put("class", meta.classId)
                put("portrait", meta.portraitId)
                put("code", meta.code)
                put("at", meta.at)
            }
        }.toString()
    }
}

/** One of the player's saved heroes. */
data class HeroCharacter(val id: String = UUID.randomUUID().toString(), val name: String, val classId: String, val portraitId: Int)

/**
 * The player's heroes, kept on this device. One is selected; that hero's name, class and
 * portrait are what the table and the mesh see. The Kotlin twin of RRNet's CharacterRoster.
 */
class CharacterRoster(private val store: KeyValueStore) {
    data class State(val characters: List<HeroCharacter> = emptyList(), val selectedId: String? = null) {
        val selected: HeroCharacter? get() = characters.firstOrNull { it.id == selectedId }
    }

    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Called whenever the selected hero changes or is edited (wired by the app). */
    var onSelect: ((HeroCharacter) -> Unit)? = null

    private fun load(): State {
        val list = try {
            val raw = store.getString("characters") ?: "[]"
            val arr: JsonArray = Json.parseToJsonElement(raw).jsonArray
            arr.map { el ->
                val o = el.jsonObject
                HeroCharacter(
                    id = o.getValue("id").jsonPrimitive.content,
                    name = o.getValue("name").jsonPrimitive.content,
                    classId = o.getValue("classId").jsonPrimitive.content,
                    portraitId = o.getValue("portraitId").jsonPrimitive.int,
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
        val selected = store.getString("selectedCharacter")?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
        return State(list, selected)
    }

    private fun persist(s: State) {
        val arr = buildJsonArray {
            s.characters.forEach { h ->
                add(buildJsonObject {
                    put("id", h.id)
                    put("name", h.name)
                    put("classId", h.classId)
                    put("portraitId", h.portraitId)
                })
            }
        }
        store.putString("characters", arr.toString())
        store.putString("selectedCharacter", s.selectedId)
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
        PlayerReset.clearSaved(store)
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
