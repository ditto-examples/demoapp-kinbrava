package com.ditto.runeraid.cocos

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Tactile feedback matching `android/net/TableClient.kt` (`buzz` and `buzzWarning`).
 * Failures (devices without a vibrator, permissions) are ignored cleanly.
 */
object CocosHaptics {
    /** Short one-shot pulse: 40 ms incoming heal, 50 ms regular hit, 120 ms knockdown or ability hit. */
    @JvmStatic
    fun buzz(context: Context?, ms: Long) {
        if (context == null || ms <= 0L) return
        runCatching {
            val vibrator = context.getSystemService(Vibrator::class.java) ?: return
            vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** Telegraph warning on the local player: two short pulses (`[0, 70, 60, 70]`). */
    @JvmStatic
    fun buzzWarning(context: Context?) {
        if (context == null) return
        runCatching {
            val vibrator = context.getSystemService(Vibrator::class.java) ?: return
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 70, 60, 70), -1))
        }
    }
}
