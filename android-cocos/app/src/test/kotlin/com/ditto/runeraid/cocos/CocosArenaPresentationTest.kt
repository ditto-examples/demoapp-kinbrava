package com.ditto.runeraid.cocos

import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.ditto.runeraid.net.ArenaDuelLayout as ProductionDuelLayout
import com.ditto.runeraid.net.ArenaMessage as ProductionMessage
import com.ditto.runeraid.net.ArenaMessagePhase as ProductionMessagePhase
import com.ditto.runeraid.net.ArenaStage as ProductionStage
import com.ditto.runeraid.net.CardKind as ProductionCardKind
import com.ditto.runeraid.net.frameArt
import com.ditto.runeraid.net.pictureArt
import com.ditto.runeraid.net.tag

class CocosArenaPresentationTest {
    @Test
    fun exhaustiveDuelLayoutParityWithProduction() {
        val widths = listOf(280, 300, 312, 344, 390, 412, 479, 480, 658, 720, 721, 768, 829, 1232, 1600, 2000)
        val heights = listOf(240, 300, 330, 420, 519, 520, 600, 700, 719, 720, 900, 1150)
        val scales = listOf(0.85f, 1f, 1.15f, 1.3f, 2f)
        var cases = 0
        for (width in widths) for (height in heights) for (scale in scales) {
            for (tight in listOf(false, true)) for (partySize in listOf(1, 2)) for (fill in listOf(false, true)) {
                val messageScale = scale.coerceAtMost(CocosReplayViewport.MESSAGE_FONT_SCALE_MAX)
                val fontScale = scale.coerceAtMost(CocosReplayViewport.DUEL_FONT_SCALE_MAX)
                val expected = ProductionDuelLayout.of(
                    width, height, messageScale, fontScale, tight, partySize, fillWidth = fill,
                )
                val actual = CocosArenaDuelLayout.of(
                    width, height, messageScale, fontScale, tight, partySize, fillWidth = fill,
                )
                assertEquals(expected.vector(), actual.vector(), "$width×$height@$scale tight=$tight party=$partySize fill=$fill")
                cases++
            }
        }
        assertEquals(7_680, cases)
    }

    @Test
    fun viewportUsesProductionCapsTightnessAndTabletFill() {
        val phone = CocosReplayViewport.fromPixels(390, 844, 1f, 2f)
        assertEquals(1.3f, phone.fontScale)
        assertEquals(1.15f, phone.messageScale)
        assertFalse(phone.tight)
        assertFalse(phone.fillWidth)
        assertFalse(phone.short)

        val foldCover = CocosReplayViewport.fromPixels(312, 690, 1f, 1.3f)
        assertTrue(foldCover.tight)
        assertFalse(foldCover.short)
        assertFalse(foldCover.fillWidth)

        val landscape = CocosReplayViewport.fromPixels(800, 330, 1f, 1f)
        assertTrue(landscape.tight)
        assertTrue(landscape.short)
        assertFalse(landscape.fillWidth)

        val tablet = CocosReplayViewport.fromPixels(1280, 800, 1f, 1f)
        assertTrue(tablet.fillWidth)
        assertFalse(tablet.tight)

        val density = CocosReplayViewport.fromPixels(1170, 2532, 3f, 1f)
        assertEquals(390, density.widthDp)
        assertEquals(844, density.heightDp)
    }

    @Test
    fun tabletFillFollowsTheDeviceSmallestWidthNotTheWindow() {
        // The Compose Arena reads smallestScreenWidthDp; a split-screen tablet window is still a tablet.
        val splitScreenTablet = CocosReplayViewport.fromPixels(600, 800, 1f, 1f, smallestWidthDp = 800)
        assertTrue(splitScreenTablet.fillWidth)

        // A big phone in landscape is not a tablet: its smallestScreenWidthDp stays below 720.
        val bigPhone = CocosReplayViewport.fromPixels(1000, 500, 1f, 1f, smallestWidthDp = 411)
        assertFalse(bigPhone.fillWidth)

        // Without the device value the window's own shortest side is the fallback.
        assertTrue(CocosReplayViewport.fromPixels(1280, 800, 1f, 1f, null).fillWidth)
        assertFalse(CocosReplayViewport.fromPixels(1000, 500, 1f, 1f, null).fillWidth)
    }

    @Test
    fun snapshotLayoutIncludesTheFullProductionShell() {
        val viewport = CocosReplayViewport.fromPixels(390, 844, 1f, 1f)
        val layout = snapshotLayout(viewport)
        assertEquals(16, layout.message.x)
        assertEquals(62, layout.message.y) // 16 top + 36 title + 10 gap.
        assertEquals(390 - 16 - 3, layout.message.x + layout.message.w) // MessageCardShell's shadow reservation.
        assertEquals(844 - 16, layout.party.y + layout.party.h)
        assertEquals(layout.message.y + layout.message.h + 3 + 8, layout.backdrop.y)
        assertEquals(layout.backdrop.y + layout.backdrop.h + 8, layout.hand.y)
        assertEquals(layout.hand.y + layout.hand.h + 8, layout.party.y)

        val short = snapshotLayout(CocosReplayViewport.fromPixels(800, 330, 1f, 1f))
        assertEquals(54, short.message.y) // Short shell: 8 top + 36 title + 10 gap.
        assertEquals(330 - 8, short.party.y + short.party.h)

        val tablet = snapshotLayout(CocosReplayViewport.fromPixels(1280, 800, 1f, 1f))
        assertEquals(1280 - 32, tablet.columnWidth)
        assertEquals(16, tablet.columnX)
    }

    @Test
    fun replayMessagesMatchProduction() {
        val stage = CocosArenaStage.forOverride("lava_bridge")!!
        val productionStage = ProductionStage.forOverride("lava_bridge")!!
        val phases = listOf(
            CocosArenaMessagePhase.LOBBY to ProductionMessagePhase.LOBBY,
            CocosArenaMessagePhase.WAITING to ProductionMessagePhase.WAITING,
            CocosArenaMessagePhase.CONNECTING to ProductionMessagePhase.CONNECTING,
            CocosArenaMessagePhase.COUNTDOWN to ProductionMessagePhase.COUNTDOWN,
            CocosArenaMessagePhase.LIVE to ProductionMessagePhase.LIVE,
            CocosArenaMessagePhase.WON to ProductionMessagePhase.WON,
            CocosArenaMessagePhase.LOST to ProductionMessagePhase.LOST,
            CocosArenaMessagePhase.DRAW to ProductionMessagePhase.DRAW,
        )
        for ((ours, theirs) in phases) for (selected in listOf(false, true)) {
            assertEquals(
                ProductionMessage.lines(theirs, productionStage, 3, "Vex", "Firebolt 42", matchId = "AB12", openCount = 0, detail = "detail", selected = selected),
                CocosArenaMessage.lines(ours, stage, 3, "Vex", "Firebolt 42", matchId = "AB12", openCount = 0, detail = "detail", selected = selected),
            )
        }
    }

    @Test
    fun cardArtFramesAndArenaTagsMatchProduction() {
        val balance = Balance.default
        for (card in balance.cards) {
            val kind = com.ditto.runeraid.net.cardKindOf(card.element?.name?.lowercase())
            assertEquals("cards/${ProductionCardKind.pictureArt(card.id)}.png", CocosArenaAssets.card(card.id))
            assertEquals("ui/${kind.frameArt}.png", CocosArenaAssets.frame(card.element))
            assertEquals(
                ProductionCardKind.tag(card.element?.name?.lowercase(), card.target.wireName(), arena = true),
                CocosArenaAssets.tag(card, solo = true),
                card.id,
            )
            assertEquals(
                ProductionCardKind.tag(card.element?.name?.lowercase(), card.target.wireName(), arena = false),
                CocosArenaAssets.tag(card, solo = false),
                card.id,
            )
        }
        assertEquals("SELF", CocosArenaAssets.tag(balance.card("cover_trail"), solo = true))
        assertEquals("ALLY", CocosArenaAssets.tag(balance.card("cover_trail"), solo = false))
        assertEquals("ALLY · SELF", CocosArenaAssets.tag(balance.card("oakskin"), solo = false))
        assertEquals("portraits/portrait_02.png", CocosArenaAssets.portrait(2))
        assertEquals("portraits/portrait_03.png", CocosArenaAssets.portrait(3))
        assertEquals("steel", CocosArenaAssets.frameKind(Element.PHYSICAL))
        assertEquals("support", CocosArenaAssets.frameKind(null))
    }

    private fun ProductionDuelLayout.vector(): List<Int> = listOf(
        split.message, split.backdrop, split.actions, split.hand, split.party,
        columnWidth, cardMaxWidth, cardMaxHeight, if (large) 1 else 0,
    )

    private fun CocosArenaDuelLayout.vector(): List<Int> = listOf(
        split.message, split.backdrop, split.actions, split.hand, split.party,
        columnWidth, cardMaxWidth, cardMaxHeight, if (large) 1 else 0,
    )

    private fun snapshotLayout(viewport: CocosReplayViewport): CocosReplayLayout {
        val balance = Balance.default
        val initial = com.ditto.runeraid.replay.ArenaReplayEngine(balance, 0).advanceTo(0)
        val state = CocosReplayState(
            CocosReplayPhase.COUNTDOWN, 0, 3, initial.local, initial.opponent,
        )
        return CocosReplaySnapshotFactory.create(state, viewport, false, 1, balance).layout
    }

    private fun CardTarget.wireName(): String = when (this) {
        CardTarget.MONSTER -> "monster"
        CardTarget.ALLY -> "ally"
        CardTarget.CASTER -> "self"
        CardTarget.ALLY_OR_SELF -> "allyOrSelf"
    }
}
