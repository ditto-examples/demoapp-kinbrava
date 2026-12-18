package com.ditto.runeraid.cocos

import android.content.Context
import android.media.RingtoneManager
import android.util.Log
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

    /**
     * The tournament call alert (Decision 6; phase 5, Decision 9): YOU'RE UP for a new match, one 300 ms buzz and the
     * system notification sound. `TournamentClient.onCallAlert` calls it once per match id, only while the tournament page
     * shows ([TournamentPageGate]). A phone with no vibrator or no notification sound skips that part. Same as the
     * retired Compose `playCallAlert`; Swift twin `CallAlert.play()`.
     */
    @JvmStatic
    fun callAlert(context: Context?) {
        if (context == null) return
        runCatching {
            val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(300, VibrationEffect.DEFAULT_AMPLITUDE))
        }.onFailure { Log.w("RuneRaid", "call alert: no vibration (${it.message})") }
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val mediaAudible = audio == null || audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) > 0
        callAlertSound(mediaAudible) {
            runCatching {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                RingtoneManager.getRingtone(context, uri)?.play()
            }.onFailure { Log.w("RuneRaid", "call alert: no sound (${it.message})") }
        }
    }

    /**
     * The call alert's sound: the game's YOU'RE UP sting when it will be heard (SOUND on, Master and Music above 0, and
     * the media volume up: [mediaAudible]), else [ringtone] (the system's notification sound, as before): a call must
     * be heard at a booth.
     */
    fun callAlertSound(mediaAudible: Boolean = true, ringtone: () -> Unit) {
        if (mediaAudible && CocosSound.stingAudible) CocosSound.cue("sting.youre_up") else ringtone()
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
