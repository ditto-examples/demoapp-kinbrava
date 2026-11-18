package com.ditto.runeraid.android.presence

/**
 * One row in the search results card. [isLocal] rows are listed (so a lit "you" makes sense
 * while the rest dims) but can't be picked: the local peer is never focusable.
 */
data class PeerSearchMatch(
    val key: String,
    val name: String,
    /** Device code / device name, shown under the name. */
    val subtitle: String,
    val isLocal: Boolean,
    /** Search haystack, lower-cased: hero name, device code, device name, peer key. */
    internal val haystack: List<String>,
)

/**
 * Pure matching rules behind the peer search. Port of Ditto Edge Studio (Android)
 * `PresencePeerSearch`, matching on the game's fields as well as device name and peer key.
 */
object PresencePeerSearch {
    const val KEY_DISPLAY_LIMIT: Int = 16

    /** Every peer the search can find: remote peers, the cloud node, then this device last. */
    fun candidates(model: PresenceGraphModel): List<PeerSearchMatch> {
        val (local, remote) = model.nodes.partition { it.isLocal }
        return (remote + local).map { node ->
            val d = node.detail
            val code = d?.deviceCode
            val subtitle = listOfNotNull(codeLabel(code), d?.deviceName).joinToString(" · ")
            PeerSearchMatch(
                key = node.peerId,
                name = node.displayName,
                subtitle = subtitle,
                isLocal = node.isLocal,
                haystack = listOfNotNull(d?.heroName, code, codeLabel(code), d?.deviceName, node.peerId, node.displayName).map { it.lowercase() },
            )
        }
    }

    /** Case-insensitive substring match; the query is trimmed and whitespace alone matches nothing. */
    fun matches(candidates: List<PeerSearchMatch>, query: String): List<PeerSearchMatch> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return candidates.filter { c -> c.haystack.any { it.contains(needle) } }
    }

    fun isActive(query: String): Boolean = query.isNotBlank()

    /** Null when the box is empty (no dimming); an EMPTY set when nothing matches (dim everything). */
    fun matchIds(candidates: List<PeerSearchMatch>, query: String): Set<String>? {
        if (!isActive(query)) return null
        return matches(candidates, query).mapTo(mutableSetOf()) { it.key }
    }

    fun truncatedKey(key: String): String = if (key.length > KEY_DISPLAY_LIMIT) "${key.take(KEY_DISPLAY_LIMIT)}…" else key
}
