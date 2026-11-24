package com.ditto.runeraid.net

/**
 * One of the 16 PvP arenas (design `docs/superpowers/specs/2026-11-22-pvp-arena-look-design.md`). Its backdrop is the
 * installed `background_arena_<id>.png` (art set `art/arenas`), drawn like a Raid room through [wing]. Presentation
 * only: no rules, no balance. Swift twin: `ArenaStage` in RRFormat `ArenaStage.swift` (same vectors).
 */
data class ArenaStage(val id: String, val name: String) {
    /** The background name the room backdrop loads (`background_<wing>.png`). */
    val wing: String get() = "arena_$id"

    companion object {
        /** In the spec's order: the arena for a seed is `ALL[seed mod 16]`. Names as in `art/arenas/arenas.json`. */
        val ALL: List<ArenaStage> = listOf(
            ArenaStage("colosseum", "Roman Colosseum"),
            ArenaStage("jungle_colosseum", "Jungle Colosseum"),
            ArenaStage("frozen_lake", "Frozen Lake"),
            ArenaStage("lava_bridge", "Lava Bridge"),
            ArenaStage("storm_rooftop", "Storm Rooftop"),
            ArenaStage("sunken_temple", "Sunken Temple"),
            ArenaStage("desert_ruins", "Desert Ruins"),
            ArenaStage("spider_nest", "Spider Nest"),
            ArenaStage("haunted_graveyard", "Haunted Graveyard"),
            ArenaStage("mushroom_grove", "Mushroom Grove"),
            ArenaStage("clockwork_forge", "Clockwork Forge"),
            ArenaStage("sky_bridge", "Sky Bridge"),
            ArenaStage("dragons_hoard", "Dragon's Hoard"),
            ArenaStage("volcano_crater", "Volcano Crater"),
            ArenaStage("moonlit_shrine", "Moonlit Shrine"),
            ArenaStage("pirate_deck", "Pirate Ship Deck"),
        )

        /** The match's arena: both phones read the same `seed` from the match document. Any Int (0, negative) is valid. */
        fun forSeed(seed: Int): ArenaStage = ALL[Math.floorMod(seed, ALL.size)]

        /** The `--es arenaStage <id>` test switch: the arena with that id, or null for null or an unknown id. */
        fun forOverride(id: String?): ArenaStage? = id?.trim()?.let { want -> ALL.firstOrNull { it.id == want } }

        /** The arena to show: a known override wins, else the seed's. */
        fun pick(seed: Int, override: String?): ArenaStage = forOverride(override) ?: forSeed(seed)
    }
}

/** The Arena's match phases as the Message card sees them. */
enum class ArenaMessagePhase { LOBBY, WAITING, CONNECTING, COUNTDOWN, LIVE, WON, LOST, DRAW }

/**
 * The Arena's Message card lines (at most 2), Raid's Message card shared. The texts are today's Arena screen texts,
 * moved here so Android and iOS say the same thing. Players are named by hero name, never by slot. Swift twin:
 * `ArenaMessage` in RRFormat.
 */
object ArenaMessage {
    /**
     * [matchId]: WAITING's "Match <id>". [openCount]: LOBBY's "None yet…" only with no open match. [detail]: the result's
     * second line (today's "You x/y HP · <name> x/y HP"). [selected]: LIVE with a card picked shows "Now tap your opponent".
     */
    fun lines(phase: ArenaMessagePhase, stage: ArenaStage, countdownS: Int, opponentName: String?, lastLine: String?,
              matchId: String? = null, openCount: Int = 0, detail: String? = null, selected: Boolean = false): List<String> {
        val name = opponentName?.trim()?.takeIf { it.isNotEmpty() }
        val second = detail?.trim()?.takeIf { it.isNotEmpty() }
        return when (phase) {
            ArenaMessagePhase.LOBBY -> listOfNotNull("OPEN MATCHES NEARBY",
                if (openCount == 0) "None yet. Create one, or wait for someone nearby to." else null)
            ArenaMessagePhase.WAITING -> listOfNotNull(matchId?.trim()?.takeIf { it.isNotEmpty() }?.let { "Match $it" },
                "Waiting for an opponent to join…")
            ArenaMessagePhase.CONNECTING -> listOf("Opponent: ${name ?: "…"}", "Connecting peer to peer… (no host)")
            // Whole seconds, at least 1, as today's countdown.
            ArenaMessagePhase.COUNTDOWN -> listOf("${stage.name} — ${maxOf(1, countdownS)}")
            ArenaMessagePhase.LIVE -> listOfNotNull(
                lastLine?.trim()?.takeIf { it.isNotEmpty() },
                if (selected) "Now tap your opponent" else "Drag a card onto ${name ?: "your opponent"}",
            )
            ArenaMessagePhase.WON -> listOfNotNull("VICTORY", second)
            ArenaMessagePhase.LOST -> listOfNotNull("DEFEAT", second)
            ArenaMessagePhase.DRAW -> listOfNotNull("DRAW", second)
        }.take(2)
    }
}

/**
 * The LIVE Message card's first line: the newer of the last hit on me and my last cast result, by the client's feedback
 * order (`CastFeedback.seq`, set by `ArenaClient`). Pure, so a recreated screen (fold / unfold) picks the same one.
 * Swift twin: `ArenaFeedback` in RRFormat (Task 3).
 */
object ArenaFeedback {
    fun newest(hit: TableClient.CastFeedback?, result: TableClient.CastFeedback?): TableClient.CastFeedback? = when {
        hit == null -> result
        result == null -> hit
        result.seq > hit.seq -> result
        else -> hit
    }
}

/** The duel screen's heights, top to bottom, in dp; they sum to the height given. */
data class ArenaSplit(val message: Int, val backdrop: Int, val actions: Int, val hand: Int, val party: Int)

/**
 * The duel screen's vertical split (one column): Message card · arena backdrop (the opponent) · action bar (0 in
 * Stage 1) · hand · party (your card with the power gauge). Swift twin: `ArenaLayout` in RRFormat.
 */
object ArenaLayout {
    /** The party card's power gauge, at least this tall (never smaller than today's power bar). */
    const val GAUGE_DP = 28
    /** The party area shows the arena art zoomed this much from the bottom centre… */
    const val ZOOM = 1.6f
    /** …under a black overlay at this alpha. */
    const val SHADE = 0.45f

    /** The smallest a party member's card gets: the gauge plus its name, portrait and HP. */
    const val MEMBER_MIN_DP = GAUGE_DP + 60
    /** A party member's card when there is room. */
    const val MEMBER_DP = 120
    /** The backdrop never goes below this while the party can still give way. */
    const val BACKDROP_MIN_DP = 120
    /**
     * Today's Arena hand (`ArenaDuel` → `Hand()`): the card row's tallest card (`PlayerLayout.cardMaxHeight`, 140, or
     * 116 when tight) plus the row's 6 + 6 padding. The hint line above it moves into the Message card.
     */
    const val HAND_DP = 140 + 12
    const val HAND_TIGHT_DP = 116 + 12

    /** [tight] is the screen's `PlayerLayout.tight` (the hand's shorter cards). */
    fun split(heightDp: Int, partySize: Int, fontScale: Float, tight: Boolean): ArenaSplit {
        val members = maxOf(1, partySize)
        val message = Math.round(FightMessageLayout.cardHeight * fontScale.toDouble()).toInt()
        val hand = if (tight) HAND_TIGHT_DP else HAND_DP
        val actions = 0
        val fixed = message + actions + hand
        val partyMin = members * MEMBER_MIN_DP
        var party = members * MEMBER_DP
        // The backdrop takes the rest; under its minimum, the party gives way first, down to its own minimum.
        if (heightDp - fixed - party < BACKDROP_MIN_DP) party = maxOf(partyMin, heightDp - fixed - BACKDROP_MIN_DP)
        // Not even room for both minimums: the party (your gauge) keeps what is left and the backdrop shrinks.
        party = minOf(party, maxOf(0, heightDp - fixed))
        val backdrop = maxOf(0, heightDp - fixed - party)
        return ArenaSplit(message, backdrop, actions, heightDp - message - backdrop - actions - party, party)
    }
}

/**
 * The duel's sizes for its whole area ([widthDp] × [heightDp], dp): the split, the column's width, and how big the hand's
 * cards, the opponent card and your party card get. Swift twin: `ArenaDuelLayout` in RRFormat (Task 3).
 *
 * The rules:
 * - **Arena is always one column** (user, 2026-11-22: "In arena mode I thought we agreed this would be collapsed to a
 *   single view"): Message · arena · action bar · hand · party, in every orientation and window size (phones, the
 *   Fold5 cover and inner screen in portrait and landscape, tablets). Never two columns.
 * - **A tablet fills the width** (user, 2026-11-23: "grow wider", still one column): when the window's smallest width is
 *   at least [TABLET_SW_DP] ([fillWidth]; the Pixel Tablet, 800, in both orientations), the column is the whole area, the
 *   arena, opponent and party cards stretch with it, and each hand card takes its quarter of the row at [CARD_ASPECT]
 *   (past [CARD_MAX_DP] × [CARD_TALL_MAX_DP]) while the arena keeps at least [TABLET_ARENA_SHARE] of the height they
 *   share (in landscape the height decides). Below that (phones in either
 *   orientation, the Fold5's inner screen at 690, its cover) the column stays at most [MAX_COLUMN_DP] wide, centred, and
 *   nothing changes.
 * - **A wide column uses the width** ([LARGE_DP] and up; user, "way too much wasted space"): the cards grow to a quarter of
 *   the row (up to [CARD_MAX_DP] wide, [CARD_ASPECT] tall, at most [CARD_TALL_MAX_DP]), the opponent and party cards get
 *   their large size (the gauge [GAUGE_LARGE_DP]), and the arena takes the rest, never under [BACKDROP_LARGE_MIN_DP]
 *   (the hand gives way first; else the plain split).
 * - **A short window (landscape) keeps the column usable:** the arena shrinks first, down to [BACKDROP_SHORT_MIN_DP]; then
 *   the cards shrink to fit (not under [CARD_MIN_DP]); the party keeps its card and the 28 dp gauge.
 */
data class ArenaDuelLayout(
    val split: ArenaSplit,
    /** The column's width (dp): the area's width, at most [MAX_COLUMN_DP] unless it fills a tablet, centred. */
    val columnWidth: Int,
    /** The hand's cards at their widest and tallest (dp). */
    val cardMaxWidth: Int,
    val cardMaxHeight: Int,
    /** Large opponent and party cards (a wide column). */
    val large: Boolean,
) {
    companion object {
        const val GAP_DP = 8
        const val CARD_GAP_DP = 8
        /** Raid's widest card (`MAX_CARD_WIDTH`). */
        const val CARD_DEFAULT_MAX_DP = 132
        const val CARD_MAX_DP = 140
        const val CARD_ASPECT = 1.4f
        const val CARD_TALL_MAX_DP = 176
        const val CARD_MIN_DP = 72
        const val LARGE_DP = 480
        const val MAX_COLUMN_DP = 720
        /** A window at least this wide in its smallest dimension is a tablet: the column fills it ([of]'s `fillWidth`). */
        const val TABLET_SW_DP = 720
        /** On a tablet the arena keeps at least this share of the height it shares with the hand. */
        const val TABLET_ARENA_SHARE = 0.45f
        const val GAUGE_LARGE_DP = 40
        const val BACKDROP_LARGE_MIN_DP = 200
        const val BACKDROP_SHORT_MIN_DP = 80

        /** The large party card's height per member: padding, the gauge and three text lines that grow with [fontScale]. */
        fun largeMemberDp(fontScale: Float): Int = Math.round(86 + 58 * fontScale.toDouble()).toInt()

        /**
         * [messageScale]: the Message card's font scale (capped lower than the rest); [fontScale]: the duel's;
         * [partySize]: the cards in the party area (1 in a real 1v1; 2 in the 2v2 mock, the teammate above you);
         * [fillWidth]: the window is a tablet (smallest width ≥ [TABLET_SW_DP]): the column takes the whole width.
         */
        fun of(widthDp: Int, heightDp: Int, messageScale: Float, fontScale: Float, tight: Boolean, partySize: Int = 1,
               fillWidth: Boolean = false): ArenaDuelLayout {
            val column = if (fillWidth) widthDp else minOf(widthDp, MAX_COLUMN_DP)
            val baseCardH = if (tight) ArenaLayout.HAND_TIGHT_DP - 12 else ArenaLayout.HAND_DP - 12
            val usable = heightDp - 3 * GAP_DP
            val s = ArenaLayout.split(usable, partySize, messageScale, tight)
            if (column >= LARGE_DP) {
                val party = maxOf(s.party, largeMemberDp(fontScale) * maxOf(1, partySize))
                if (column > MAX_COLUMN_DP) {
                    // A tablet: each card takes its quarter of the row at the card aspect, but the arena keeps at least
                    // TABLET_ARENA_SHARE of the height the hand and the arena share (and its large minimum): in landscape
                    // the height decides, and the card narrows to keep its aspect.
                    var cardW = (column - 3 * CARD_GAP_DP) / 4
                    var cardH = Math.round(cardW * CARD_ASPECT)
                    val room = usable - s.message - s.actions - party
                    val handMax = room - maxOf(BACKDROP_LARGE_MIN_DP, Math.round(room * TABLET_ARENA_SHARE)) - 12
                    if (cardH > handMax) { cardH = handMax; cardW = Math.round(cardH / CARD_ASPECT) }
                    if (cardH >= baseCardH) {
                        return ArenaDuelLayout(ArenaSplit(s.message, room - (cardH + 12), s.actions, cardH + 12, party), column, cardW, cardH, large = true)
                    }
                }
                val cardW = legacyCardWidth(column, minOf(CARD_MAX_DP, (column - 3 * CARD_GAP_DP) / 4))
                var cardH = maxOf(baseCardH, minOf(CARD_TALL_MAX_DP, Math.round(minOf(CARD_MAX_DP, cardW) * CARD_ASPECT)))
                // The arena keeps at least BACKDROP_LARGE_MIN_DP: the bigger hand gives way first, then the large sizes.
                var backdrop = usable - s.message - s.actions - (cardH + 12) - party
                if (backdrop < BACKDROP_LARGE_MIN_DP) cardH = maxOf(baseCardH, cardH - (BACKDROP_LARGE_MIN_DP - backdrop))
                backdrop = usable - s.message - s.actions - (cardH + 12) - party
                if (backdrop >= BACKDROP_LARGE_MIN_DP) {
                    return ArenaDuelLayout(ArenaSplit(s.message, backdrop, s.actions, cardH + 12, party), column, cardW, cardH, large = true)
                }
            }
            if (s.backdrop >= BACKDROP_SHORT_MIN_DP) {
                return ArenaDuelLayout(s, column, legacyCardWidth(column, CARD_DEFAULT_MAX_DP), baseCardH, large = false)
            }
            // Short: the arena has shrunk to its floor; the cards shrink to fit what is left (the party keeps the split's).
            val cardH = maxOf(CARD_MIN_DP, minOf(baseCardH, usable - s.message - s.actions - s.party - BACKDROP_SHORT_MIN_DP - 12))
            val backdrop = maxOf(0, usable - s.message - s.actions - (cardH + 12) - s.party)
            return ArenaDuelLayout(ArenaSplit(s.message, backdrop, s.actions, cardH + 12, s.party), column, legacyCardWidth(column, CARD_DEFAULT_MAX_DP), cardH, large = false)
        }

        /**
         * A card's width outside the tablet branch: as given, except on a tablet's full-width column, where the cards are
         * held to their width ([ArenaDuel] caps them there) and get exactly what a quarter of the [MAX_COLUMN_DP] column gave
         * them before, so a tablet that can't fit the large hand (2v2 in landscape) looks as it did.
         */
        private fun legacyCardWidth(column: Int, width: Int): Int =
            if (column > MAX_COLUMN_DP) (MAX_COLUMN_DP - 3 * CARD_GAP_DP) / 4 else width
    }
}

/** The lobby's line when Ditto didn't start on this phone (CREATE is greyed out). Swift twin: `ArenaOffline` (RRFormat), same text. */
object ArenaOffline {
    fun line(dittoError: String?): String =
        "The Arena needs Ditto, which didn't start on this phone" + (dittoError?.let { ": $it" } ?: ".")
}
