package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.stats.RecordDocs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PocArenaChecksTest {
    @Test
    fun complementaryOutcomesFlopWinAndLoseAndKeepDraw() {
        assertEquals(ArenaResult.LOSE, PocArenaChecks.complementary(ArenaResult.WIN))
        assertEquals(ArenaResult.WIN, PocArenaChecks.complementary(ArenaResult.LOSE))
        assertEquals(ArenaResult.DRAW, PocArenaChecks.complementary(ArenaResult.DRAW))
    }

    @Test
    fun aConsistentPairNeedsOneRecordPerHeroWithComplementaryOutcomes() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN)

        assertTrue(PocArenaChecks.isConsistentPair(mine, theirs))
        assertTrue(PocArenaChecks.isConsistentPair(theirs, mine))
    }

    @Test
    fun aPairWithTheSameOutcomeIsNotConsistent() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.LOSE)

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
    }

    @Test
    fun aPairThatDoesNotNameEachOtherIsNotConsistent() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-someone-else", outcome = ArenaResult.WIN)

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
    }

    @Test
    fun aClaimableRecordIsNotAnAcceptablePairMember() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN, codeHash = "abc123")

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
    }

    @Test
    fun aNonBotPairIsConsistentWhenNeitherSideHasBots() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE, bots = false)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN, bots = false)

        assertTrue(PocArenaChecks.isConsistentPair(mine, theirs))
        assertTrue(PocArenaChecks.isConsistentPair(theirs, mine))
    }

    @Test
    fun aMixedBotAndHumanPairIsNotConsistent() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE, bots = true)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN, bots = false)

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
        assertFalse(PocArenaChecks.isConsistentPair(theirs, mine))
    }

    @Test
    fun aHumanPairAllowsOpponentClaimHashOnlyWhenExplicitlyPermitted() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE, bots = false)
        val theirs = record(
            hero = "hero-kotlin",
            opponent = "hero-cpp",
            outcome = ArenaResult.WIN,
            bots = false,
            codeHash = "abc123",
        )

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
        assertTrue(PocArenaChecks.isConsistentPair(mine, theirs, requireBothNonClaimable = false))
    }

    @Test
    fun recordsOfDifferentMatchesAreNotAPair() {
        val mine = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val theirs = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN, matchId = "OTHER")

        assertFalse(PocArenaChecks.isConsistentPair(mine, theirs))
    }

    @Test
    fun oneRecordPerHeroRejectsDuplicatesAndRejectsAnEmptySet() {
        val first = record(hero = "hero-cpp", opponent = "hero-kotlin", outcome = ArenaResult.LOSE)
        val second = record(hero = "hero-kotlin", opponent = "hero-cpp", outcome = ArenaResult.WIN)

        assertTrue(PocArenaChecks.exactlyOneRecordPerHero(listOf(first, second)))
        assertFalse(PocArenaChecks.exactlyOneRecordPerHero(listOf(first, first)))
        assertFalse(PocArenaChecks.exactlyOneRecordPerHero(emptyList()))
    }

    private fun record(
        hero: String,
        opponent: String,
        outcome: ArenaResult,
        matchId: String = "CP1A",
        bots: Boolean = true,
        codeHash: String? = null,
    ) = ArenaRecord(
        matchId = matchId,
        playedAtMs = 1_700_000_000_000,
        eventName = "C++ Arena Smoke 🧪",
        me = ArenaSide(heroId = hero, deviceCode = "ABCD", characterName = hero, classId = "rogue", portraitId = 3),
        opponent = ArenaSide(heroId = opponent, deviceCode = "EFGH", characterName = opponent, classId = "mage", portraitId = 6),
        outcome = outcome,
        hpLeft = 0,
        damageDealt = 142,
        hasBots = bots,
        codeHash = codeHash,
    )
}

class PocArenaLeaderboardTest {
    @Test
    fun ranksArenaResultsByEventAndExcludesBotMatches() {
        val docs = listOf(
            arenaDoc("M1", "hero-a", "AAAA", "Aria 🧪", "hero-b", "BBBB", "Bram", ArenaResult.WIN, "Booth 1", hasBots = false),
            arenaDoc("M1", "hero-b", "BBBB", "Bram", "hero-a", "AAAA", "Aria 🧪", ArenaResult.LOSE, "Booth 1", hasBots = false),
            arenaDoc("M2", "hero-a", "AAAA", "Aria 🧪", "hero-c", "CCCC", "Bot", ArenaResult.WIN, "Booth 1", hasBots = true),
            arenaDoc("M2", "hero-c", "CCCC", "Bot", "hero-a", "AAAA", "Aria 🧪", ArenaResult.LOSE, "Booth 1", hasBots = true),
            arenaDoc("M3", "hero-b", "BBBB", "Bram", "hero-c", "CCCC", "Cora", ArenaResult.WIN, "Other Event", hasBots = false),
            arenaDoc("M3", "hero-c", "CCCC", "Cora", "hero-b", "BBBB", "Bram", ArenaResult.LOSE, "Other Event", hasBots = false),
        )
        val arrayJson = "[${docs.joinToString(",")}]"

        val booth = PocArenaLeaderboard.rankFromJsonArrays(arrayJson, "[]", "Booth 1")
        assertEquals(1, booth.size)
        assertEquals("Aria 🧪", booth[0].name)
        assertEquals(1, booth[0].wins)
        assertEquals(1, booth[0].matches)
        assertEquals(100, booth[0].winPercent)

        val all = PocArenaLeaderboard.rankFromJsonArrays(arrayJson, "[]", null)
        assertEquals(2, all.size)
        assertEquals(1, all.first { it.heroId == "hero-b" }.wins)
        assertEquals(2, all.first { it.heroId == "hero-b" }.matches)
        assertEquals(50, all.first { it.heroId == "hero-b" }.winPercent)
    }

    @Test
    fun computesLatencyPercentilesFromMillis() {
        val summary = PocLatencySummary.fromMillis(listOf(50, 10, 20, 40, 30))!!
        assertEquals(5, summary.count)
        assertEquals(30.0, summary.p50Ms, 0.01)
        assertEquals(40.0, summary.p95Ms, 0.01)
        assertEquals(40.0, summary.p99Ms, 0.01)
        assertEquals(50.0, summary.maxMs, 0.01)
    }

    private fun arenaDoc(
        matchId: String,
        heroId: String,
        heroCode: String,
        name: String,
        oppId: String,
        oppCode: String,
        oppName: String,
        outcome: ArenaResult,
        eventName: String,
        hasBots: Boolean,
    ): String = RecordDocs.arenaWriteJson(
        ArenaRecord(
            matchId = matchId,
            playedAtMs = 1_700_000_000_000L,
            eventName = eventName,
            me = ArenaSide(heroId, heroCode, name, "rogue", 3),
            opponent = ArenaSide(oppId, oppCode, oppName, "mage", 6),
            outcome = outcome,
            hpLeft = if (outcome == ArenaResult.WIN) 80 else 0,
            damageDealt = 200,
            hasBots = hasBots,
            codeHash = null,
        ),
    )
}

class PocPeerMetadataTest {
    @Test
    fun encodesProductionKeysAndExtractsDeviceCodeForMatchingPeer() {
        val metaJson = PocPeerMetadata.encode("Aria 🧪", "rogue", 3, "WXYZ", PocPeerMetadata.PLACE_ARENA)
        val obj = Json.parseToJsonElement(metaJson).jsonObject
        assertEquals("Aria 🧪", obj.getValue("name").jsonPrimitive.content)
        assertEquals("rogue", obj.getValue("class").jsonPrimitive.content)
        assertEquals(3, obj.getValue("portrait").jsonPrimitive.int)
        assertEquals("WXYZ", obj.getValue("code").jsonPrimitive.content)
        assertEquals("arena", obj.getValue("at").jsonPrimitive.content)

        val peersJson = """[{"peerKey":"pk-other","metadata":{"code":"1234"}},{"peerKey":"pk-target","deviceName":"Pixel 10a","metadata":$metaJson,"transports":["Wifi","Bluetooth"]}]"""
        assertEquals("WXYZ", PocPeerMetadata.deviceCodeForPeer(peersJson, "pk-target"))
        assertEquals("", PocPeerMetadata.deviceCodeForPeer(peersJson, "pk-missing"))
        val (peerName, transports) = PocPeerMetadata.peerRouteForPeer(peersJson, "pk-target")
        assertEquals("Aria 🧪", peerName)
        assertEquals(listOf("Bluetooth", "Wifi"), transports)
    }
}

class PocLatencySummaryTest {
    @Test
    fun computesPercentilesAndMaxInMilliseconds() {
        val samples = (1L..100L).map { it * 1_000_000L }
        val summary = checkNotNull(PocLatencySummary.fromNanos(samples))
        assertEquals(100, summary.count)
        assertEquals(50.0, summary.p50Ms, 0.01)
        assertEquals(95.0, summary.p95Ms, 0.01)
        assertEquals(99.0, summary.p99Ms, 0.01)
        assertEquals(100.0, summary.maxMs, 0.01)
    }
}
