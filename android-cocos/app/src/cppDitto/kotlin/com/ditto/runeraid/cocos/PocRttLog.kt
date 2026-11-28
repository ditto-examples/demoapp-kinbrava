package com.ditto.runeraid.cocos

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Arm C (C++ Ditto) Ping/Pong RTT CSV logger matching `android/net`'s `RttLog.kt` schema so
 * `tools/latency/summarize.py` works identically across Arms A, B, and C.
 * Optionally mirrors to an app-external directory so non-debuggable release APKs can still
 * expose CSVs via `adb pull` without `run-as`, and logs `DITTO_CPP_ARENA RTT_SUMMARY` on close.
 */
class PocRttLog private constructor(
    private val file: File,
    private val mirrorFile: File?,
    private val role: String,
    private val localDevice: String,
) {
    val path: String get() = file.absolutePath
    val mirrorPath: String? get() = mirrorFile?.absolutePath
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "poc-arena-rttlog").apply { isDaemon = true }
    }
    private val samplesMs = ArrayList<Int>(256)
    @Volatile private var lastPeerDevice: String = ""
    @Volatile private var lastTransports: String = "routed"

    fun append(peerKey: String, peerDevice: String, rttMs: Int, transports: List<String>) {
        val route = transports.joinToString("+").ifEmpty { "routed" }
        val cleanPeer = clean(peerDevice)
        synchronized(samplesMs) {
            samplesMs.add(rttMs)
            lastPeerDevice = cleanPeer
            lastTransports = route
        }
        val line = "${System.currentTimeMillis()},$role,$localDevice,$peerKey,$cleanPeer,$rttMs,$route\n"
        writer.execute {
            runCatching { file.appendText(line) }
            mirrorFile?.let { mirror -> runCatching { mirror.appendText(line) } }
        }
    }

    fun close() {
        writer.shutdown()
        runCatching { writer.awaitTermination(250, TimeUnit.MILLISECONDS) }
        val (summary, peer, route) = synchronized(samplesMs) {
            Triple(PocLatencySummary.fromMillis(samplesMs), lastPeerDevice, lastTransports)
        }
        if (summary != null) {
            Log.i(
                TAG,
                "DITTO_CPP_ARENA RTT_SUMMARY reason=close role=$role local=$localDevice peer=${peer.ifEmpty { "<none>" }} " +
                    "transports=$route count=${summary.count} p50_ms=${"%.1f".format(summary.p50Ms)} " +
                    "p95_ms=${"%.1f".format(summary.p95Ms)} p99_ms=${"%.1f".format(summary.p99Ms)} " +
                    "max_ms=${"%.1f".format(summary.maxMs)} csv=${mirrorFile?.absolutePath ?: file.absolutePath}",
            )
        }
    }

    companion object {
        private const val TAG = "RuneRaidCocos"
        const val HEADER = "wall_time_ms,role,local_device,peer_key,peer_device,rtt_ms,transports\n"

        private fun clean(s: String) = s.replace(",", " ")

        fun create(
            dir: File,
            role: String,
            localDevice: String,
            mirrorDir: File? = null,
        ): PocRttLog? = runCatching {
            val latency = File(dir, "latency").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyy-MM-dd'T'HHmmss", Locale.US).format(Date())
            val device = clean(localDevice.ifBlank { "android" })
            val filename = "rtt-$role-${device.replace(" ", "_")}-$stamp.csv"
            val file = File(latency, filename)
            file.writeText(HEADER)
            val mirrorFile = mirrorDir?.let { base ->
                runCatching {
                    val mDir = File(base, "latency").apply { mkdirs() }
                    File(mDir, filename).apply { writeText(HEADER) }
                }.getOrNull()
            }
            PocRttLog(file, mirrorFile, role, device)
        }.getOrNull()
    }
}
