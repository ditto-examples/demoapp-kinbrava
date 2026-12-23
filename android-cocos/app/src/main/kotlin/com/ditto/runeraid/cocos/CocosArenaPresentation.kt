package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.Element
import kotlin.math.roundToInt

/** Presentation-only Arena stage twin. No android/net code is linked into the POC's main source set. */
data class CocosArenaStage(val id: String, val name: String) {
    val asset: String get() = "backgrounds/background_arena_$id.png"

    companion object {
        val ALL: List<CocosArenaStage> = listOf(
            CocosArenaStage("colosseum", "Roman Colosseum"),
            CocosArenaStage("jungle_colosseum", "Jungle Colosseum"),
            CocosArenaStage("frozen_lake", "Frozen Lake"),
            CocosArenaStage("lava_bridge", "Lava Bridge"),
            CocosArenaStage("storm_rooftop", "Storm Rooftop"),
            CocosArenaStage("sunken_temple", "Sunken Temple"),
            CocosArenaStage("desert_ruins", "Desert Ruins"),
            CocosArenaStage("spider_nest", "Spider Nest"),
            CocosArenaStage("haunted_graveyard", "Haunted Graveyard"),
            CocosArenaStage("mushroom_grove", "Mushroom Grove"),
            CocosArenaStage("clockwork_forge", "Clockwork Forge"),
            CocosArenaStage("sky_bridge", "Sky Bridge"),
            CocosArenaStage("dragons_hoard", "Dragon's Hoard"),
            CocosArenaStage("volcano_crater", "Volcano Crater"),
            CocosArenaStage("moonlit_shrine", "Moonlit Shrine"),
            CocosArenaStage("pirate_deck", "Pirate Ship Deck"),
        )

        fun forSeed(seed: Int): CocosArenaStage = ALL[Math.floorMod(seed, ALL.size)]
        fun forOverride(id: String?): CocosArenaStage? =
            id?.trim()?.let { wanted -> ALL.firstOrNull { it.id == wanted } }
        fun pick(seed: Int, override: String?): CocosArenaStage = forOverride(override) ?: forSeed(seed)
    }
}

enum class CocosArenaMessagePhase { LOBBY, WAITING, CONNECTING, COUNTDOWN, LIVE, WON, LOST, DRAW }

/** The pure-Kotlin twin of android/net ArenaMessage, including its two-line and hint rules. */
object CocosArenaMessage {
    fun lines(
        phase: CocosArenaMessagePhase,
        stage: CocosArenaStage,
        countdownS: Int,
        opponentName: String?,
        lastLine: String?,
        matchId: String? = null,
        openCount: Int = 0,
        detail: String? = null,
        selected: Boolean = false,
    ): List<String> {
        val name = opponentName?.trim()?.takeIf { it.isNotEmpty() }
        val second = detail?.trim()?.takeIf { it.isNotEmpty() }
        return when (phase) {
            CocosArenaMessagePhase.LOBBY -> listOfNotNull(
                "OPEN MATCHES NEARBY",
                if (openCount == 0) "None yet. Create one, or wait for someone nearby to." else null,
            )
            CocosArenaMessagePhase.WAITING -> listOfNotNull(
                matchId?.trim()?.takeIf { it.isNotEmpty() }?.let { "Match $it" },
                "Waiting for an opponent to join…",
            )
            CocosArenaMessagePhase.CONNECTING -> listOf(
                "Opponent: ${name ?: "…"}",
                "Connecting peer to peer… (no host)",
            )
            CocosArenaMessagePhase.COUNTDOWN -> listOf("${stage.name} — ${maxOf(1, countdownS)}")
            CocosArenaMessagePhase.LIVE -> listOfNotNull(
                lastLine?.trim()?.takeIf { it.isNotEmpty() },
                if (selected) "Now tap your opponent" else "Drag a card onto ${name ?: "your opponent"}",
            )
            CocosArenaMessagePhase.WON -> listOfNotNull("VICTORY", second)
            CocosArenaMessagePhase.LOST -> listOfNotNull("DEFEAT", second)
            CocosArenaMessagePhase.DRAW -> listOfNotNull("DRAW", second)
        }.take(2)
    }
}

/** The duel screen's heights, top to bottom, in dp; they sum to the height given. */
data class CocosArenaSplit(val message: Int, val backdrop: Int, val actions: Int, val hand: Int, val party: Int)

/** Exact pure-Kotlin twin of android/net ArenaLayout. */
object CocosArenaLayout {
    const val GAUGE_DP = 28
    const val ZOOM = 1.6f
    const val SHADE = 0.45f
    const val MEMBER_MIN_DP = GAUGE_DP + 60
    const val MEMBER_DP = 120
    const val BACKDROP_MIN_DP = 120
    const val HAND_DP = 140 + 12
    const val HAND_TIGHT_DP = 116 + 12
    private const val MESSAGE_CARD_DP = 8 + 24 + 2 + 20 + 8

    fun split(heightDp: Int, partySize: Int, fontScale: Float, tight: Boolean): CocosArenaSplit {
        val members = maxOf(1, partySize)
        val message = (MESSAGE_CARD_DP * fontScale.toDouble()).roundToInt()
        val hand = if (tight) HAND_TIGHT_DP else HAND_DP
        val actions = 0
        val fixed = message + actions + hand
        val partyMin = members * MEMBER_MIN_DP
        var party = members * MEMBER_DP
        if (heightDp - fixed - party < BACKDROP_MIN_DP) {
            party = maxOf(partyMin, heightDp - fixed - BACKDROP_MIN_DP)
        }
        party = minOf(party, maxOf(0, heightDp - fixed))
        val backdrop = maxOf(0, heightDp - fixed - party)
        return CocosArenaSplit(message, backdrop, actions, heightDp - message - backdrop - actions - party, party)
    }
}

/**
 * Exact pure-Kotlin twin of android/net ArenaDuelLayout. The C++ renderer consumes these sizes; it does not
 * implement a third set of layout rules.
 */
data class CocosArenaDuelLayout(
    val split: CocosArenaSplit,
    val columnWidth: Int,
    val cardMaxWidth: Int,
    val cardMaxHeight: Int,
    val large: Boolean,
) {
    companion object {
        const val GAP_DP = 8
        const val CARD_GAP_DP = 8
        const val CARD_DEFAULT_MAX_DP = 132
        const val CARD_MAX_DP = 140
        const val CARD_ASPECT = 1.4f
        const val CARD_TALL_MAX_DP = 176
        const val CARD_MIN_DP = 72
        const val LARGE_DP = 480
        const val MAX_COLUMN_DP = 720
        const val TABLET_SW_DP = 720
        const val TABLET_ARENA_SHARE = 0.45f
        const val GAUGE_LARGE_DP = 40
        const val BACKDROP_LARGE_MIN_DP = 200
        const val BACKDROP_SHORT_MIN_DP = 80

        fun largeMemberDp(fontScale: Float): Int = (86 + 58 * fontScale.toDouble()).roundToInt()

        fun of(
            widthDp: Int,
            heightDp: Int,
            messageScale: Float,
            fontScale: Float,
            tight: Boolean,
            partySize: Int = 1,
            fillWidth: Boolean = false,
        ): CocosArenaDuelLayout {
            val column = if (fillWidth) widthDp else minOf(widthDp, MAX_COLUMN_DP)
            val baseCardH = if (tight) CocosArenaLayout.HAND_TIGHT_DP - 12 else CocosArenaLayout.HAND_DP - 12
            val usable = heightDp - 3 * GAP_DP
            val s = CocosArenaLayout.split(usable, partySize, messageScale, tight)
            if (column >= LARGE_DP) {
                val party = maxOf(s.party, largeMemberDp(fontScale) * maxOf(1, partySize))
                if (column > MAX_COLUMN_DP) {
                    var cardW = (column - 3 * CARD_GAP_DP) / 4
                    var cardH = (cardW * CARD_ASPECT).roundToInt()
                    val room = usable - s.message - s.actions - party
                    val handMax = room - maxOf(
                        BACKDROP_LARGE_MIN_DP,
                        (room * TABLET_ARENA_SHARE).roundToInt(),
                    ) - 12
                    if (cardH > handMax) {
                        cardH = handMax
                        cardW = (cardH / CARD_ASPECT).roundToInt()
                    }
                    if (cardH >= baseCardH) {
                        return CocosArenaDuelLayout(
                            CocosArenaSplit(s.message, room - (cardH + 12), s.actions, cardH + 12, party),
                            column, cardW, cardH, large = true,
                        )
                    }
                }
                val cardW = legacyCardWidth(column, minOf(CARD_MAX_DP, (column - 3 * CARD_GAP_DP) / 4))
                var cardH = maxOf(
                    baseCardH,
                    minOf(CARD_TALL_MAX_DP, (minOf(CARD_MAX_DP, cardW) * CARD_ASPECT).roundToInt()),
                )
                var backdrop = usable - s.message - s.actions - (cardH + 12) - party
                if (backdrop < BACKDROP_LARGE_MIN_DP) {
                    cardH = maxOf(baseCardH, cardH - (BACKDROP_LARGE_MIN_DP - backdrop))
                }
                backdrop = usable - s.message - s.actions - (cardH + 12) - party
                if (backdrop >= BACKDROP_LARGE_MIN_DP) {
                    return CocosArenaDuelLayout(
                        CocosArenaSplit(s.message, backdrop, s.actions, cardH + 12, party),
                        column, cardW, cardH, large = true,
                    )
                }
            }
            if (s.backdrop >= BACKDROP_SHORT_MIN_DP) {
                return CocosArenaDuelLayout(
                    s, column, legacyCardWidth(column, CARD_DEFAULT_MAX_DP), baseCardH, large = false,
                )
            }
            val cardH = maxOf(
                CARD_MIN_DP,
                minOf(baseCardH, usable - s.message - s.actions - s.party - BACKDROP_SHORT_MIN_DP - 12),
            )
            val backdrop = maxOf(0, usable - s.message - s.actions - (cardH + 12) - s.party)
            return CocosArenaDuelLayout(
                CocosArenaSplit(s.message, backdrop, s.actions, cardH + 12, s.party),
                column, legacyCardWidth(column, CARD_DEFAULT_MAX_DP), cardH, large = false,
            )
        }

        private fun legacyCardWidth(column: Int, width: Int): Int =
            if (column > MAX_COLUMN_DP) (MAX_COLUMN_DP - 3 * CARD_GAP_DP) / 4 else width
    }
}

/** The installed nine-slice metrics and Compose colours for one card frame. */
data class CocosArenaFrameStyle(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val banner: String,
)

/** Kinbrava Pixel is packaged from the canonical Android font assets by the existing Gradle source set. */
object CocosArenaAssets {
    const val FONT_REGULAR = "font/kinbrava_pixel_regular.ttf"
    const val FONT_MEDIUM = "font/kinbrava_pixel_regular.ttf"
    const val FONT_SEMI_BOLD = "font/kinbrava_pixel_bold.ttf"
    const val FONT_BOLD = "font/kinbrava_pixel_bold.ttf"

    fun portrait(id: Int): String = "portraits/portrait_${id.toString().padStart(2, '0')}.png"
    fun card(cardId: String): String = "cards/card_$cardId.png"
    fun frame(element: Element?): String = "ui/card_frame_${frameKind(element)}.png"

    /** PortraitDot's ring colours, indexed exactly like the production four-colour palette. */
    fun portraitColor(id: Int): String = listOf("F28C40", "66A6F2", "F2CC4D", "B373F2")[
        Math.floorMod(id - 1, 4)
    ]

    /** PowerBar's class colour (the replay hero is a rogue, hence Action orange). */
    fun powerColor(classId: String): String = when (classId) {
        "mage" -> "73C7FF"
        "cleric" -> "FFD75E"
        else -> "FF8C33"
    }

    fun elementColor(element: Element): String = when (element) {
        Element.PHYSICAL -> "CCC7BD"
        Element.FIRE -> "FF613D"
        Element.ICE -> "73C7FF"
        Element.HOLY -> "FFD75E"
        Element.POISON -> "73E066"
        Element.NATURE -> "52E6B6"
        Element.SHADOW -> "C89DFF"
    }

    /** Exact twin of android/net CardKind.framePixelScale. */
    fun frameScale(cardWidth: Float, cardHeight: Float): Float {
        val byWidth = cardWidth / (195f * 1.2f)
        val byHeight = cardHeight / (300f * 0.85f)
        return maxOf(0.4f, minOf(byWidth, byHeight))
    }

    /** Canonical art/ui/ui.json metrics and FightViews.kt's CardKind.banner colour. */
    fun frameStyle(element: Element?): CocosArenaFrameStyle = when (element) {
        Element.PHYSICAL -> CocosArenaFrameStyle(27, 26, 27, 25, "CFD6DE")
        Element.FIRE -> CocosArenaFrameStyle(27, 30, 27, 26, "FF994A")
        Element.ICE -> CocosArenaFrameStyle(27, 26, 27, 25, "9EE3FF")
        Element.HOLY -> CocosArenaFrameStyle(19, 19, 19, 18, "FFD66B")
        Element.POISON -> CocosArenaFrameStyle(32, 29, 31, 32, "99E666")
        Element.NATURE -> CocosArenaFrameStyle(32, 29, 31, 32, "52E6B6")
        Element.SHADOW -> CocosArenaFrameStyle(32, 29, 31, 32, "C89DFF")
        null -> CocosArenaFrameStyle(27, 26, 27, 25, "CCB8FF")
    }

    /** physical/fire/ice/holy/poison/support, matching CardKind.frameArt. */
    fun frameKind(element: Element?): String = when (element) {
        Element.PHYSICAL -> "steel"
        Element.FIRE -> "fire"
        Element.ICE -> "ice"
        Element.HOLY -> "gold"
        Element.POISON -> "poison"
        Element.NATURE -> "poison"
        Element.SHADOW -> "support"
        null -> "support"
    }

    fun tag(card: CardDef): String = when (card.target) {
        CardTarget.CASTER -> "SELF"
        CardTarget.ALLY -> "ALLY"
        CardTarget.ALLY_OR_SELF -> "SELF"
        CardTarget.MONSTER -> when (val element = card.element) {
            Element.FIRE, Element.ICE, Element.HOLY, Element.POISON, Element.NATURE, Element.SHADOW -> element.name
            else -> "STRIKE"
        }
    }

    val replayStage: CocosArenaStage get() = forReplay()
    private fun forReplay(): CocosArenaStage =
        requireNotNull(CocosArenaStage.forOverride(ArenaReplay.STAGE_ID))
}
