package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Envelope

enum class StreamTopic(val wire: String, val reliable: Boolean) {
    CTRL("rr_ctrl", true),
    LIVE("rr_live", false),
}

enum class HubRole { HOST, PLAYER, ARENA }

data class HubPeer(
    val peerKey: String,
    val deviceName: String,
    val openTopics: Set<StreamTopic>,
    val rttMs: Int?,
    val rttMedianMs: Int?,
    /** The last 60 round trips (one per second), oldest first, for the live graph. */
    val rttHistory: List<Int>,
    /** Direct Ditto connections between us and this peer. Empty = routed via another peer. */
    val transports: List<String>,
    val receivedPerSec: Map<StreamTopic, Int>,
)

data class MeshLink(val a: String, val b: String, val type: String)

/** A decoded message for the app (Ping/Pong are handled inside the hub). */
data class HubMessage(val peerKey: String, val topic: StreamTopic, val envelope: Envelope)

data class HubState(
    val peers: List<HubPeer> = emptyList(),
    val mesh: List<MeshLink> = emptyList(),
    val localName: String = "",
    val events: List<String> = emptyList(),
    val rttLogPath: String = "",
)

object StreamConstants {
    const val TAG = "RuneRaid"
    /**
     * 4: themed runs (castle Wing values, castle monster and Blood Tithe wire ids old builds don't know).
     * 5: room results (RoomResults / ContinueRoom): an older phone never continues, so every room would wait out the timeout for it.
     * 6: the Greenmaw jungle (Normal): jungle Wing values, jungle monster and Thunder Rush wire ids old builds don't know.
     * 7: Ditto Office (hidden run): the Office Cubes Wing, Adam Fish (362) and his moves 708–711 (a new heal kind), which an
     *    older phone can't name, warn about or draw; PhaseChange.special_run.
     * 8: the Arena's kill order: ArenaCast.hlc and ArenaKo.hlc (a phone without them can't settle a double knockout the
     *    same way as its opponent) and Pong.responder_time_ms (the clock offset behind the stamps).
     * 14: eight classes, two new elements and timed setup and healing state.
     */
    const val PROTOCOL_VERSION = 14
    const val SILENCE_LIMIT_MS = 3_000L
    /**
     * One stream quiet while its peer still talks on the other topic ([StreamLiveness]). 5 s = 4 lost Pings in a
     * row; the longest gap measured on any stream in a Bluetooth-only Normal raid was 1.1 s (2026-11-20).
     */
    const val STREAM_SILENCE_LIMIT_MS = 5_000L
}
