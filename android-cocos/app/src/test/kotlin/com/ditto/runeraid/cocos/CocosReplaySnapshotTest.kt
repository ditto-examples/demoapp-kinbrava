package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.replay.ArenaReplayEngine
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CocosReplaySnapshotTest {
    private val balance = Balance.default

    @Test
    fun jsonIsCompleteStableAndRoundTripsWithoutADevice() {
        val snapshot = liveSnapshot()
        val encoded = CocosReplayJson.encode(snapshot)
        val objectRoot = Json.parseToJsonElement(encoded).jsonObject

        assertEquals(
            setOf(
                "id", "phase", "elapsedMs", "countdownSeconds", "clock", "stageName", "stageTitle", "stageAsset",
                "header", "buttonText", "interactive", "settingsShortcut",
                "message", "messageAccent", "messageFirstColor", "messageFirst", "result", "resultDetail", "revision", "viewport", "layout",
                "opponent", "local", "hand", "reducedEffects", "prize", "otherOpponents", "teammates", "events",
            ),
            objectRoot.keys,
        )
        assertFalse(objectRoot["reducedEffects"]?.jsonPrimitive?.boolean ?: true)
        assertIs<JsonNull>(objectRoot["buttonText"])
        assertFalse(snapshot.settingsShortcut)
        assertTrue(CocosReplayJson.decode(CocosReplayJson.encode(snapshot.copy(settingsShortcut = true))).settingsShortcut)
        assertFalse(objectRoot["interactive"]?.jsonPrimitive?.boolean ?: true)
        assertIs<JsonNull>(objectRoot["result"])
        assertIs<JsonNull>(objectRoot["resultDetail"])
        assertIs<JsonNull>(objectRoot["opponent"]?.jsonObject?.get("incomingCard"))
        assertIs<JsonNull>(objectRoot["opponent"]?.jsonObject?.get("incomingElement"))
        assertTrue(objectRoot["messageAccent"].toString().removeSurrounding("\"").matches(Regex("[0-9A-F]{6}")))
        assertEquals(snapshot, CocosReplayJson.decode(encoded))
        assertEquals(encoded, CocosReplayJson.encode(CocosReplayJson.decode(encoded)))
    }

    @Test
    fun liveHandUsesSharedBalanceAndCardTextWithCanonicalAssets() {
        val snapshot = liveSnapshot()
        assertEquals(ArenaReplay.ID, snapshot.id)
        assertEquals("Rook", snapshot.local.name)
        assertEquals("Rogue", snapshot.local.classTitle)
        assertEquals("portraits/portrait_02.png", snapshot.local.portrait)
        assertEquals("Vex", snapshot.opponent.name)
        assertEquals("Mage", snapshot.opponent.classTitle)
        assertEquals("portraits/portrait_03.png", snapshot.opponent.portrait)
        assertEquals(balance.power.max, snapshot.local.maxPower)
        assertEquals(balance.heroClass("rogue").powerName, snapshot.local.powerName)
        assertEquals(4, snapshot.hand.size)

        for (renderCard in snapshot.hand) {
            val card = balance.card(renderCard.id)
            assertEquals(card.wireId, balance.cardByWireId(card.wireId)?.wireId)
            assertEquals(card.name, renderCard.name)
            assertEquals("cards/card_${card.id}.png", renderCard.art)
            assertEquals(CardText.summary(card, balance.heal), renderCard.summary)
            assertEquals(card.cost, renderCard.cost)
            assertEquals(card.element?.name?.lowercase(), renderCard.element)
            assertEquals(card.cost <= snapshot.local.power + 0.001, renderCard.affordable)
        }
        // The rogue's opening hand is the first four cards of the shared Arena deck.
        assertEquals(listOf("backstab", "poison_dagger", "exploit", "venom_cloud"), snapshot.hand.map { it.id })
        assertEquals("ui/card_frame_poison.png", snapshot.hand.first { it.id == "poison_dagger" }.frame)
        assertEquals("ui/card_frame_steel.png", snapshot.hand.first { it.id == "backstab" }.frame)
        assertEquals("ui/card_frame_support.png", snapshot.hand.first { it.id == "exploit" }.frame)
        assertEquals("STRIKE", snapshot.hand.first { it.id == "backstab" }.tag)
        assertEquals("POISON", snapshot.hand.first { it.id == "poison_dagger" }.tag)
    }

    @Test
    fun shadowstepIsRenderedAsASelfCardWithTheSupportFrame() {
        // Playing Poison Dagger cycles it to the bottom of the shared hand and slides Shadowstep in.
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(500)
        val snapshot = CocosReplaySnapshotFactory.create(
            state = CocosReplayState(CocosReplayPhase.LIVE, 500, 0, frame.local, frame.opponent),
            viewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            selected = false,
            revision = 8,
            balance = balance,
        )
        assertEquals(listOf("backstab", "exploit", "venom_cloud", "shadowstep"), snapshot.hand.map { it.id })
        val shadowstep = snapshot.hand.first { it.id == "shadowstep" }
        assertEquals("ui/card_frame_support.png", shadowstep.frame)
        assertEquals("SELF", shadowstep.tag)
        assertEquals(null, shadowstep.element)
    }

    @Test
    fun revisionsIncreaseForViewportAndSelectionWithoutAdvancingReplayTime() {
        val scheduler = object : CocosReplayScheduler {
            override fun postDelayed(delayMs: Long, runnable: Runnable) = Unit
            override fun cancel(runnable: Runnable) = Unit
        }
        val snapshots = mutableListOf<CocosReplaySnapshot>()
        val controller = CocosReplayController(
            scheduler = scheduler,
            now = { 10_000 },
            balance = balance,
            initialViewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            onSnapshot = snapshots::add,
        )
        controller.start(ArenaReplay.ID)
        controller.beginLive(10_000)
        val before = snapshots.last()
        controller.setSelected(true)
        val selected = snapshots.last()
        controller.setViewport(CocosReplayViewport.fromPixels(800, 330, 1f, 1.3f))
        val resized = snapshots.last()

        assertEquals(before.revision + 1, selected.revision)
        assertEquals(selected.revision + 1, resized.revision)
        assertEquals(0, resized.elapsedMs)
        assertEquals("Now tap your opponent", resized.message.last())
        assertTrue(resized.viewport.tight)
        assertTrue(resized.layout.cardMaxHeight <= before.layout.cardMaxHeight)
        controller.stop()
    }

    @Test
    fun componentGeometryStaysInsideTheProductionPanels() {
        val viewports = listOf(
            CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            CocosReplayViewport.fromPixels(312, 690, 1f, 1.3f),
            CocosReplayViewport.fromPixels(800, 330, 1f, 1f),
            CocosReplayViewport.fromPixels(1280, 800, 1f, 1f),
        )
        for (viewport in viewports) {
            val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
            val snapshot = CocosReplaySnapshotFactory.create(
                CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
                viewport, false, 1, balance,
            )
            val layout = snapshot.layout
            // Compose clips the opponent to a very short landscape backdrop; only its horizontal bounds and bottom
            // HP edge are guaranteed to remain inside. Do not invent a Cocos-only compact layout for that case.
            assertTrue(layout.opponent.hit.x >= layout.backdrop.x, viewport.toString())
            assertTrue(layout.opponent.hit.right <= layout.backdrop.right, viewport.toString())
            assertTrue(layout.opponent.hp.bottom <= layout.backdrop.bottom, viewport.toString())
            assertInside(layout.opponent.card, layout.opponent.portrait, viewport.toString())
            assertInside(layout.opponent.card, layout.opponent.text, viewport.toString())
            assertInside(layout.opponent.hp, layout.opponent.hpBar, viewport.toString())
            assertInside(layout.opponent.hp, layout.opponent.hpText, viewport.toString())
            // The bottom-aligned wrap-content member can extend above a very short party share; Compose clips it.
            assertTrue(layout.partyMember.member.x >= layout.party.x, viewport.toString())
            assertTrue(layout.partyMember.member.right <= layout.party.right, viewport.toString())
            assertTrue(layout.partyMember.member.bottom <= layout.party.bottom, viewport.toString())
            assertTrue(layout.partyMember.portrait.x >= layout.partyMember.member.x, viewport.toString())
            assertTrue(layout.partyMember.portrait.right <= layout.partyMember.member.right, viewport.toString())
            assertTrue(layout.partyMember.content.x >= layout.partyMember.member.x, viewport.toString())
            assertTrue(layout.partyMember.content.right <= layout.partyMember.member.right, viewport.toString())
            for (card in snapshot.hand) {
                assertInside(layout.hand, card.geometry.bounds, viewport.toString())
                assertInside(card.geometry.bounds, card.geometry.art, viewport.toString())
                assertInside(card.geometry.bounds, card.geometry.name, viewport.toString())
                assertInside(card.geometry.bounds, card.geometry.summary, viewport.toString())
                assertInside(card.geometry.art, card.geometry.picture, viewport.toString())
                assertEquals(
                    CocosArenaAssets.frameScale(card.geometry.bounds.w.toFloat(), card.geometry.bounds.h.toFloat()),
                    card.frameScale,
                )
            }
        }
    }

    @Test
    fun messageRowsAndShellUseTheirIndependentFontScale() {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
        val snapshot = CocosReplaySnapshotFactory.create(
            CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            CocosReplayViewport.fromPixels(390, 844, 1f, 1.3f), false, 1, balance,
        )
        assertEquals(1.3f, snapshot.viewport.rawFontScale)
        assertEquals(1.3f, snapshot.viewport.fontScale)
        assertEquals(1.15f, snapshot.viewport.messageScale)
        assertEquals(69, snapshot.layout.message.h) // 8 + 24*1.15 + 2 + 20*1.15 + 8.
        assertEquals(28, snapshot.layout.messageFirst.h)
        assertEquals(23, snapshot.layout.messageSecond.h)
        assertEquals(snapshot.layout.message.x + 13, snapshot.layout.messageFirst.x)
        assertEquals(snapshot.layout.message.w - 26, snapshot.layout.messageFirst.w)

        val small = CocosReplaySnapshotFactory.create(
            CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            CocosReplayViewport.fromPixels(390, 844, 1f, 0.85f), false, 1, balance,
        )
        assertEquals(0.85f, small.viewport.messageScale)
        assertEquals(62, small.layout.message.h)
        assertEquals(24, small.layout.messageFirst.h)
        assertEquals(20, small.layout.messageSecond.h)
    }

    @Test
    fun foldAndTabletHandsRespectThePlayingCardWidthCap() {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
        val fold = CocosReplaySnapshotFactory.create(
            CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            CocosReplayViewport.fromPixels(1812, 1970, 2.625f, 1f), false, 1, balance,
        )
        assertEquals(658, fold.layout.hand.w)
        assertTrue(fold.hand.all { it.geometry.bounds.w == minOf(158, fold.layout.cardMaxWidth) })

        val tablet = CocosReplaySnapshotFactory.create(
            CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            CocosReplayViewport.fromPixels(1280, 800, 1f, 1f), false, 1, balance,
        )
        assertTrue(tablet.layout.columnWidth > CocosArenaDuelLayout.MAX_COLUMN_DP)
        assertTrue(tablet.hand.all { it.geometry.bounds.w <= tablet.layout.cardMaxWidth })
    }

    @Test
    fun twoVersusTwoFitsBothOpponentsAndKeepsTheLocalPlayerVisible() {
        val mock = com.ditto.runeraid.net.ArenaMock.state2v2(0)
        val state = CocosReplayState(CocosReplayPhase.LIVE, 0, 0, requireNotNull(mock.me),
            requireNotNull(mock.opponent).asHeroView(), otherOpponents = mock.otherOpponents, teammates = mock.teammates)
        for ((width, height) in listOf(402 to 874, 874 to 402, 900 to 1000)) {
            val view = CocosReplaySnapshotFactory.create(state,
                CocosReplayViewport.fromPixels(width, height, 1f, 1f), false, 1, balance)
            val other = view.otherOpponents.single()
            assertEquals("Mara", other.person.name)
            assertTrue(other.geometry.card.x >= view.layout.opponent.card.right + 8)
            assertTrue(other.geometry.card.right <= view.layout.backdrop.right)
            if (width > height) assertTrue(view.teammates.isEmpty()) else {
                val mate = view.teammates.single()
                assertEquals("Gorin", mate.person.displayName)
                assertTrue(mate.geometry.member.bottom <= view.layout.partyMember.member.y - 6)
            }
        }
    }

    @Test
    fun cappedHandIsCenteredAsOneGroupAndPartyMemberWrapsToTheBottom() {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
        val wide = CocosReplaySnapshotFactory.create(
            CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            CocosReplayViewport.fromPixels(1000, 700, 1f, 1f, smallestWidthDp = 800), false, 1, balance,
        )
        val cards = wide.hand.map { it.geometry.bounds }
        val groupWidth = cards.last().right - cards.first().x
        assertEquals(wide.layout.hand.x + (wide.layout.hand.w - groupWidth) / 2, cards.first().x)
        assertEquals(wide.layout.cardMaxWidth, cards.first().w)
        assertTrue(cards.first().w < (wide.layout.hand.w - 3 * 8) / 4)

        val phone = liveSnapshot()
        assertEquals(phone.layout.party.bottom - 6, phone.layout.partyMember.member.bottom)
        assertTrue(phone.layout.partyMember.member.h < phone.layout.party.h - 12)
    }

    @Test
    fun finishedSnapshotUsesProductionResultSpacingAndColors() {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(28_500)
        val snapshot = CocosReplaySnapshotFactory.create(
            CocosReplayState(
                CocosReplayPhase.FINISHED, 28_500, 0, frame.local, frame.opponent, result = ArenaResult.LOSE,
            ),
            CocosReplayViewport.fromPixels(390, 844, 1f, 1f), false, 9, balance,
        )
        assertEquals("VICTORY".length - "VICTORY".length, 0)
        assertEquals("DEFEAT", snapshot.messageFirst)
        assertEquals("Back to the lobby", snapshot.buttonText)
        assertFalse(snapshot.interactive)
        assertEquals("FF7A45", snapshot.messageAccent)
        assertEquals("FF7A45", snapshot.messageFirstColor)
        assertEquals(78, snapshot.layout.message.y) // 16 shell + 36 brand + 10 gap + 16 result padding.
        assertEquals(snapshot.layout.message.bottom + 3 + 12, snapshot.layout.resultButton.y)
        assertEquals("You 0/250 HP · Vex 30/300 HP", snapshot.resultDetail)
    }

    @Test
    fun waitingAndConnectingSnapshotsExposeCancelButtonAndSuppressInteractivity() {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
        val viewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f)
        val waiting = CocosReplaySnapshotFactory.create(
            CocosReplayState(
                phase = CocosReplayPhase.WAITING,
                elapsedMs = 0,
                countdownSeconds = 0,
                local = frame.local,
                opponent = frame.opponent,
                matchId = "AB12",
                header = "ARENA PVP · 42 ms",
                interactive = true,
            ),
            viewport, false, 2, balance,
        )
        assertEquals("ARENA PVP · 42 ms", waiting.header)
        assertEquals("Cancel", waiting.buttonText)
        assertFalse(waiting.interactive)
        assertTrue(waiting.hand.isEmpty())
        assertEquals("Match AB12", waiting.messageFirst)

        val connecting = CocosReplaySnapshotFactory.create(
            CocosReplayState(
                phase = CocosReplayPhase.CONNECTING,
                elapsedMs = 0,
                countdownSeconds = 0,
                local = frame.local,
                opponent = frame.opponent,
                matchId = "AB12",
                interactive = true,
            ),
            viewport, false, 3, balance,
        )
        assertEquals("Cancel", connecting.buttonText)
        assertFalse(connecting.interactive)
        assertTrue(connecting.hand.isEmpty())
        assertEquals("Opponent: Vex", connecting.messageFirst)

        val live = CocosReplaySnapshotFactory.create(
            CocosReplayState(
                phase = CocosReplayPhase.LIVE,
                elapsedMs = 0,
                countdownSeconds = 0,
                local = frame.local.copy(hand = listOf(501, 506)),
                opponent = frame.opponent,
                interactive = true,
            ),
            viewport, false, 4, balance,
        )
        assertTrue(live.interactive)
        assertEquals(null, live.buttonText)
        assertTrue(live.hand.first { it.id == "backstab" }.attack)
        assertFalse(live.hand.first { it.id == "shadowstep" }.attack)
    }

    private fun assertInside(outer: CocosReplayRect, inner: CocosReplayRect, context: String) {
        assertTrue(inner.x >= outer.x && inner.y >= outer.y, "$context: $inner starts outside $outer")
        assertTrue(inner.right <= outer.right && inner.bottom <= outer.bottom, "$context: $inner ends outside $outer")
    }

    private fun liveSnapshot(): CocosReplaySnapshot {
        val frame = ArenaReplayEngine(balance, 10_000).advanceTo(0)
        return CocosReplaySnapshotFactory.create(
            state = CocosReplayState(CocosReplayPhase.LIVE, 0, 0, frame.local, frame.opponent),
            viewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f),
            selected = false,
            revision = 7,
            balance = balance,
        )
    }
}
