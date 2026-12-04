package com.ditto.runeraid.cocos

import android.content.Context
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.PlayerNames
import java.security.SecureRandom
import java.util.UUID

/** Stable Arena identity and preferences owned by the POC app, never derived from Ditto's peer key. */
data class PocArenaIdentity(
    val playerId: String,
    val heroId: String,
    val deviceCode: String,
    val heroName: String = DEFAULT_HERO_NAME,
    val classId: String = DEFAULT_CLASS_ID,
    val portraitId: Int = DEFAULT_PORTRAIT_ID,
    val eventName: String? = null,
    val botMode: Boolean = false,
) {
    fun withOverrides(
        heroName: String? = null,
        classId: String? = null,
        portraitId: Int? = null,
        eventName: String? = null,
        eventOverrideSet: Boolean = false,
        botMode: Boolean? = null,
        balance: Balance = Balance.default,
    ): PocArenaIdentity = copy(
        heroName = sanitizeHeroName(heroName) ?: this.heroName,
        classId = normalizeClassId(classId, balance) ?: this.classId,
        portraitId = normalizePortraitId(portraitId) ?: this.portraitId,
        eventName = if (eventOverrideSet) normalizeEventName(eventName) else this.eventName,
        botMode = botMode ?: this.botMode,
    )

    companion object {
        private const val PREFS = "poc-arena-identity"
        private const val PLAYER_ID = "playerId"
        private const val HERO_ID = "heroId"
        private const val DEVICE_CODE = "deviceCode"
        private const val HERO_NAME = "heroName"
        private const val CLASS_ID = "classId"
        private const val PORTRAIT_ID = "portraitId"
        private const val EVENT_NAME = "eventName"
        private const val BOT_MODE = "botMode"
        private const val CODE_ALPHABET = "ACDEFHJKMNPRTUVWXY"

        const val DEFAULT_HERO_NAME = ArenaReplay.LOCAL_NAME
        const val DEFAULT_CLASS_ID = ArenaReplay.LOCAL_CLASS_ID
        const val DEFAULT_PORTRAIT_ID = ArenaReplay.LOCAL_PORTRAIT_ID

        private val random = SecureRandom()

        fun sanitizeHeroName(raw: String?): String? {
            if (raw == null) return null
            val collapsed = raw.filter { !it.isISOControl() }
                .trim()
                .replace(Regex(" {2,}"), " ")
            val capped = if (collapsed.length <= PlayerNames.MAX_LENGTH) {
                collapsed
            } else {
                val end = if (Character.isHighSurrogate(collapsed[PlayerNames.MAX_LENGTH - 1])) {
                    PlayerNames.MAX_LENGTH - 1
                } else {
                    PlayerNames.MAX_LENGTH
                }
                collapsed.substring(0, end)
            }.trimEnd()
            return capped.takeIf { PlayerNames.problem(it) == null }
        }

        fun normalizeClassId(raw: String?, balance: Balance = Balance.default): String? {
            val normalized = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return normalized.takeIf { id -> balance.classes.any { it.id == id } }
        }

        fun normalizePortraitId(raw: Int?): Int? = raw?.takeIf { it in 1..24 }

        fun normalizeEventName(raw: String?): String? = raw?.trim()?.takeIf { it.isNotEmpty() }

        @Synchronized
        fun load(context: Context, balance: Balance = Balance.default): PocArenaIdentity =
            load(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), balance)

        @Synchronized
        internal fun load(prefs: android.content.SharedPreferences, balance: Balance = Balance.default): PocArenaIdentity {
            val playerId = prefs.getString(PLAYER_ID, null)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
                ?: ByteArray(16).also(random::nextBytes).toHex()
            val heroId = prefs.getString(HERO_ID, null)?.takeIf(String::isNotBlank) ?: UUID.randomUUID().toString()
            val deviceCode = prefs.getString(DEVICE_CODE, null)?.takeIf { it.length == 4 }
                ?: String(CharArray(4) { CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)] })
            val heroName = sanitizeHeroName(prefs.getString(HERO_NAME, null)) ?: DEFAULT_HERO_NAME
            val classId = normalizeClassId(prefs.getString(CLASS_ID, null), balance) ?: DEFAULT_CLASS_ID
            val portraitId = normalizePortraitId(
                if (prefs.contains(PORTRAIT_ID)) prefs.getInt(PORTRAIT_ID, DEFAULT_PORTRAIT_ID) else null,
            ) ?: DEFAULT_PORTRAIT_ID
            val eventName = normalizeEventName(prefs.getString(EVENT_NAME, null))
            val botMode = prefs.getBoolean(BOT_MODE, false)
            val loaded = PocArenaIdentity(
                playerId = playerId,
                heroId = heroId,
                deviceCode = deviceCode,
                heroName = heroName,
                classId = classId,
                portraitId = portraitId,
                eventName = eventName,
                botMode = botMode,
            )
            writePrefs(prefs, loaded)
            return loaded
        }

        /** Persists hero, event, and bot settings while keeping playerId/heroId/deviceCode immutable. */
        @Synchronized
        fun save(context: Context, identity: PocArenaIdentity, balance: Balance = Balance.default): PocArenaIdentity =
            save(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), identity, balance)

        @Synchronized
        internal fun save(
            prefs: android.content.SharedPreferences,
            identity: PocArenaIdentity,
            balance: Balance = Balance.default,
        ): PocArenaIdentity {
            val existing = load(prefs, balance)
            val updated = existing.copy(
                heroName = sanitizeHeroName(identity.heroName) ?: existing.heroName,
                classId = normalizeClassId(identity.classId, balance) ?: existing.classId,
                portraitId = normalizePortraitId(identity.portraitId) ?: existing.portraitId,
                eventName = normalizeEventName(identity.eventName),
                botMode = identity.botMode,
            )
            writePrefs(prefs, updated)
            return updated
        }

        private fun writePrefs(prefs: android.content.SharedPreferences, identity: PocArenaIdentity) {
            val editor = prefs.edit()
                .putString(PLAYER_ID, identity.playerId)
                .putString(HERO_ID, identity.heroId)
                .putString(DEVICE_CODE, identity.deviceCode)
                .putString(HERO_NAME, identity.heroName)
                .putString(CLASS_ID, identity.classId)
                .putInt(PORTRAIT_ID, identity.portraitId)
                .putBoolean(BOT_MODE, identity.botMode)
            if (identity.eventName != null) {
                editor.putString(EVENT_NAME, identity.eventName)
            } else {
                editor.remove(EVENT_NAME)
            }
            editor.commit()
        }
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
