package com.ditto.runeraid.net

import java.io.File
import java.util.concurrent.Executors

/**
 * Appends one CSV row per Ping/Pong round trip. Same columns as the Swift RttLog.
 * File: <app files>/latency/rtt-<role>-<device>-<start>.csv. Pull it with
 *   adb shell run-as com.ditto.runeraid cat files/latency/<file> > rtt.csv
 * and summarize with tools/latency/summarize.py.
 */
class RttLog private constructor(private val file: File, private val role: String, private val localDevice: String) {
    val path: String get() = file.absolutePath
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "runeraid-rttlog").apply { isDaemon = true } }

    fun append(peerKey: String, peerDevice: String, rttMs: Int, transports: List<String>) {
        val line = "${System.currentTimeMillis()},$role,$localDevice,$peerKey,${clean(peerDevice)},$rttMs," +
            "${transports.joinToString("+").ifEmpty { "routed" }}\n"
        writer.execute { runCatching { file.appendText(line) } }
    }

    companion object {
        const val HEADER = "wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports\n"

        private fun clean(s: String) = s.replace(",", " ")

        fun create(dir: File, role: String, localDevice: String): RttLog? = runCatching {
            val latency = File(dir, "latency").apply { mkdirs() }
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd'T'HHmmss", java.util.Locale.US).format(java.util.Date())
            val device = clean(localDevice)
            val file = File(latency, "rtt-$role-${device.replace(" ", "_")}-$stamp.csv")
            file.writeText(HEADER)
            RttLog(file, role, device)
        }.getOrNull()
    }
}
