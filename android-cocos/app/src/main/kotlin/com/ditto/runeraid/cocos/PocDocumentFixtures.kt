package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.ClaimRecord
import com.ditto.runeraid.stats.RecordKind
import com.ditto.runeraid.stats.RunOutcome
import com.ditto.runeraid.stats.RunPlayerRow
import com.ditto.runeraid.stats.RunRecord
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Isolated, non-claimable documents for the document-only mixed-SDK spike. */
object PocDocumentFixtures {
    // Existing Arena discovery scope: unchanged 5.2 players subscribe only to this ID.
    const val MATCH_EVENT_ID = "dev"
    const val EVENT_NAME = "C++ Document Smoke 🧪"
    const val RELAY_EVENT_NAME = "C++ Relay Smoke 🧪"
    const val MATCH_ID = "CPPC"
    const val RELAY_MATCH_ID = "RLY1"
    const val RELAY_RUN_ID = "run-relay-0001"
    const val RELAY_HOST_CODE = "RLY0"
    const val RELAY_CODE_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    const val CREATED_AT_MS = 1_764_092_400_000L
    const val PLAYED_AT_MS = 1_764_092_460_000L

    private const val CREATOR_PLAYER_ID = "0123456789abcdef0123456789abcdef"
    private const val OPPONENT_PLAYER_ID = "fedcba9876543210fedcba9876543210"
    private const val CREATOR_HERO_ID = "cpp-document-hero-a"
    private const val OPPONENT_HERO_ID = "cpp-document-hero-b"

    private val creator = ArenaSide(CREATOR_HERO_ID, "CPP0", "C++ Mira 🧙", "cleric", 3)
    private val opponent = ArenaSide(OPPONENT_HERO_ID, "KOT0", "Kotlin Tess 盗贼", "rogue", 8)

    fun records(): List<ArenaRecord> = listOf(
        ArenaRecord(
            matchId = MATCH_ID,
            playedAtMs = PLAYED_AT_MS,
            eventName = EVENT_NAME,
            me = creator,
            opponent = opponent,
            outcome = ArenaResult.WIN,
            hpLeft = 120,
            damageDealt = 340,
            hasBots = false,
            codeHash = null,
        ),
        ArenaRecord(
            matchId = MATCH_ID,
            playedAtMs = PLAYED_AT_MS,
            eventName = EVENT_NAME,
            me = opponent,
            opponent = creator,
            outcome = ArenaResult.LOSE,
            hpLeft = 0,
            damageDealt = 280,
            hasBots = false,
            codeHash = null,
        ),
    )

    /** Two upserts of one document: the second player's map key must merge without deleting the first. */
    fun matchWrites(localPeerKey: String): List<JsonObject> {
        val creatorWrite = buildJsonObject {
            put("_id", id())
            put("format", "1v1")
            put("status", "lobby")
            put("seed", 424242)
            put("rules", Balance.default.version)
            put("createdAt", CREATED_AT_MS)
            put("players", JsonObject(mapOf(CREATOR_PLAYER_ID to player(creator, localPeerKey))))
        }
        val opponentWrite = buildJsonObject {
            put("_id", id())
            put("status", "done")
            put(
                "players",
                JsonObject(mapOf(OPPONENT_PLAYER_ID to player(opponent, "kotlin-document-peer-b"))),
            )
        }
        return listOf(creatorWrite, opponentWrite)
    }

    fun expectedMatch(localPeerKey: String): JsonObject = buildJsonObject {
        put("_id", id())
        put("format", "1v1")
        put("status", "done")
        put("seed", 424242)
        put("rules", Balance.default.version)
        put("createdAt", CREATED_AT_MS)
        put(
            "players",
            JsonObject(
                mapOf(
                    CREATOR_PLAYER_ID to player(creator, localPeerKey),
                    OPPONENT_PLAYER_ID to player(opponent, "kotlin-document-peer-b"),
                ),
            ),
        )
    }

    fun relayRunRecord(): RunRecord = RunRecord(
        runId = RELAY_RUN_ID,
        startedAtMs = CREATED_AT_MS,
        endedAtMs = PLAYED_AT_MS,
        hostCode = RELAY_HOST_CODE,
        tableLabel = "Relay Lab",
        eventName = RELAY_EVENT_NAME,
        difficulty = "normal",
        outcome = RunOutcome.WON,
        score = 1234,
        roomsCleared = 3,
        hasBots = false,
        team = listOf(CREATOR_HERO_ID, OPPONENT_HERO_ID).sorted(),
        players = listOf(
            RunPlayerRow(
                heroId = creator.heroId,
                deviceCode = creator.deviceCode,
                characterName = creator.characterName,
                classId = creator.classId,
                portraitId = creator.portraitId,
                isBot = false,
                damage = 420,
                healing = 90,
                saves = 1,
                codeHash = null,
            ),
            RunPlayerRow(
                heroId = opponent.heroId,
                deviceCode = opponent.deviceCode,
                characterName = opponent.characterName,
                classId = opponent.classId,
                portraitId = opponent.portraitId,
                isBot = false,
                damage = 310,
                healing = 0,
                saves = 0,
                codeHash = null,
            ),
        ),
    )

    fun relayArenaRecord(): ArenaRecord = ArenaRecord(
        matchId = RELAY_MATCH_ID,
        playedAtMs = PLAYED_AT_MS,
        eventName = RELAY_EVENT_NAME,
        me = creator,
        opponent = opponent,
        outcome = ArenaResult.WIN,
        hpLeft = 110,
        damageDealt = 360,
        hasBots = false,
        codeHash = null,
    )

    fun relayClaimRecord(): ClaimRecord = ClaimRecord(
        codeHash = RELAY_CODE_HASH,
        kind = RecordKind.RUN,
        recordId = RELAY_RUN_ID,
        hostCode = RELAY_HOST_CODE,
        claimedAtMs = PLAYED_AT_MS,
    )

    private fun id(): JsonObject = buildJsonObject {
        put("eventId", MATCH_EVENT_ID)
        put("matchId", MATCH_ID)
    }

    private fun player(side: ArenaSide, peerKey: String): JsonObject = buildJsonObject {
        put("name", side.characterName)
        put("portraitId", side.portraitId)
        put("peerKey", peerKey)
        put("heroClass", side.classId)
        put("team", 0)
    }
}
