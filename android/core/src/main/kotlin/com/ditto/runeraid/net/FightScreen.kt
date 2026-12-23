package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Wing

/**
 * The fight screen's pure choices (`FightScreenTest`), on top of FightLayout.kt's twins. Swift twins: RRFormat
 * `FightScreen.swift` (same vectors).
 */

/** [order] as it shows: no party row when nobody else is at the table (solo), so its space goes to the monsters. */
fun FightSection.Companion.shown(order: List<FightSection>, others: Int): List<FightSection> =
    if (others > 0) order else order.filter { it != FightSection.Party }

/**
 * Party frames in one column: the larger ones on normal portrait phones; compact on short windows (under 770 dp of
 * window), closed foldables and phones on their side ([tight]), and while potions lie on the floor (their buttons take
 * the height). The monster panel gives up height for the larger frames.
 */
fun FightSection.Companion.compactParty(height: Float, tight: Boolean, lootOnFloor: Boolean): Boolean =
    tight || lootOnFloor || height < 770f

/** The card frame art (art/ui → assets/ui): "card_frame_steel". */
val CardKind.frameArt: String get() = "card_frame_${name.lowercase()}"

/** A card's picture (art/cards → assets/cards), by its balance id: "card_cleave". */
fun CardKind.Companion.pictureArt(cardId: String): String = "card_$cardId"

/**
 * The little tag under a card: what it does at a glance. Attacks name their element (physical, or none: STRIKE); support
 * cards name who they go on ([target] is balance's: monster, self, ally, allyOrSelf).
 */
fun CardKind.Companion.tag(element: String?, target: String, arena: Boolean = false): String = when (target) {
    "self" -> "SELF"
    "ally" -> if (arena) "SELF" else "ALLY"
    // The Arena (1v1, nobody else to help): a card that goes on an ally or yourself can only go on yourself.
    "allyOrSelf" -> if (arena) "SELF" else "ALLY · SELF"
    else -> when (element) {
        "fire", "ice", "holy", "poison", "nature", "shadow" -> element.uppercase()
        else -> "STRIKE"
    }
}

/**
 * The card frames' dp per image pixel for a card of this size. The frame PNGs are 195×300 px; phones draw them at
 * [PHONE_FRAME_SCALE] (0.4). A wider card (a tablet's or the unfolded Fold5's, up to 132 dp) gets a larger scale so its
 * 9-slice middle stretches at most [FRAME_MAX_STRETCH] across, but never so large that it squeezes the height past
 * [FRAME_MIN_SQUEEZE]. Swift twin: `CardKind.framePixelScale` in RRFormat.
 */
fun CardKind.Companion.framePixelScale(cardWidth: Float, cardHeight: Float): Float {
    val byWidth = cardWidth / (FRAME_WIDTH_PX * FRAME_MAX_STRETCH)
    val byHeight = cardHeight / (FRAME_HEIGHT_PX * FRAME_MIN_SQUEEZE)
    return maxOf(PHONE_FRAME_SCALE, minOf(byWidth, byHeight))
}
const val PHONE_FRAME_SCALE = 0.4f
const val FRAME_WIDTH_PX = 195f
const val FRAME_HEIGHT_PX = 300f
const val FRAME_MAX_STRETCH = 1.2f
const val FRAME_MIN_SQUEEZE = 0.85f

/** Which room background the phone's monster panel shows. */
object RoomBackdrop {
    /** The wing from the latest PhaseChange; an unknown one ("") keeps the last, so the panel never goes blank. */
    fun wing(current: String, incoming: String): String = incoming.ifEmpty { current }

    /** A stream wing as its balance id ("office_cubes"); "" when unknown. RRNet `RaidSnapshot.wingID`. */
    fun wingId(wing: Wing): String =
        if (wing == Wing.WING_UNSPECIFIED) "" else wing.name.removePrefix("WING_").lowercase()

    /** The installed background for [wing] (tools/art/install_art.py). */
    fun assetPath(wing: String): String = "backgrounds/background_$wing.png"
}

/** The Message card's lines that teach the fight screen. */
object FightHint {
    /** No card picked and nothing else to say: how to play a card in this layout (two lines on the Fold5 cover). */
    const val IDLE = "Drag attacks up to a monster · support onto a teammate or YOU"
}

/**
 * Where a dragged card goes when it's let go. Today's targeting rules, with the You card as one more hero: a support card
 * dropped on a hero is played on them if they can take it, else refused; otherwise anything dropped on a living monster
 * or dragged up past the line / flicked up is released.
 */
enum class FightDrop {
    OnHero, Refuse, Release, Nothing;

    /** Where a card was let go. */
    sealed interface Zone {
        data object Monster : Zone
        /** A teammate's party card; [accepts]: the card can go on them now (the existing tap rule). */
        data class Teammate(val accepts: Boolean) : Zone
        /** The You card. */
        data object You : Zone
    }

    /** What a card does there. */
    enum class Result {
        /** An attack on the monster. */
        Attack,
        CastOnYou,
        CastOnTeammate,
        /** A card that can't go on you, let go over a monster: today's rule (a lone teammate gets it, else pick one). */
        TeammateOnly,
        /** Nothing happens. */
        Refuse,
    }

    companion object {
        fun outcome(isAttack: Boolean, overHero: Boolean, heroAccepts: Boolean, overLivingMonster: Boolean, draggedUp: Boolean): FightDrop = when {
            !isAttack && overHero -> if (heroAccepts) OnHero else Refuse
            overLivingMonster || draggedUp -> Release
            else -> Nothing
        }

        /**
         * Whether a support card can be played on a hero (the tap rule). [target] is balance's; [isMe]: the You card. On
         * you: the cards that go on yourself ([canDropOnYou]), while you're up. On a teammate (ally and allyOrSelf cards):
         * the shared rules' `castSupport` — Revive only on a knocked-down one, a heal ([healCatch]) also saves a
         * knocked-down one, every other card needs them standing, and nothing goes on the dead. So a Heal dragged onto a
         * knocked-down teammate is played, as a tap on them always was. Swift twin: `FightDrop.heroAccepts`.
         */
        fun heroAccepts(target: String, isMe: Boolean, up: Boolean, unconscious: Boolean, revive: Boolean, healCatch: Boolean): Boolean {
            if (target == "monster") return false
            if (isMe) return canDropOnYou(target) && (target == "self" || up)
            if (target != "ally" && target != "allyOrSelf") return false
            if (unconscious) return revive || healCatch
            return up && !revive
        }

        /** The shared rules let you be the card's target: self and allyOrSelf cards (Heal since 2026-11-21). */
        fun selfLegal(target: String): Boolean = canDropOnYou(target)

        /**
         * "If they drop a healing or helping card on a monster it's a self cast": any non-attack card let go over a
         * monster goes on you when you may be its target; the You card takes the same cards; a teammate takes what the
         * tap rule allows. Attacks only go on monsters.
         */
        fun result(target: String, selfLegal: Boolean, zone: Zone): Result {
            if (target == "monster") return if (zone == Zone.Monster) Result.Attack else Result.Refuse
            return when (zone) {
                Zone.Monster -> if (selfLegal) Result.CastOnYou else Result.TeammateOnly
                Zone.You -> if (selfLegal) Result.CastOnYou else Result.Refuse
                is Zone.Teammate -> if (zone.accepts) Result.CastOnTeammate else Result.Refuse
            }
        }
    }
}

/**
 * Which drop targets light up while something is picked or dragged (the party cards' and the You card's `armed`). Swift
 * twin: `FightArm` in RRFormat (same vectors).
 * [potionHeld]: a belt potion is picked or being dragged (it goes on anyone). [cardTarget]: the picked or dragged card's
 * balance target, or null.
 */
object FightArm {
    /** The party lights for a potion and for cards that can go on a teammate (ally, allyOrSelf). */
    fun party(potionHeld: Boolean, cardTarget: String?): Boolean =
        potionHeld || (cardTarget != null && cardTarget != "monster" && cardTarget != "self")

    /** The You card lights for a potion and for cards that can go on you ([canDropOnYou]). */
    fun you(potionHeld: Boolean, cardTarget: String?): Boolean = potionHeld || canDropOnYou(cardTarget)
}

/**
 * The largest square that fits, at the bottom centre (a monster's canvas standing on the room's floor), for any
 * constraints: an unbounded side ([maxWidth] / [maxHeight] null) takes the other side, and with neither bounded
 * [fallback]. MainActivity's `Modifier.squareAtBottom`.
 */
data class SquareAtBottom(val width: Int, val height: Int, val side: Int, val x: Int, val y: Int) {
    companion object {
        fun of(maxWidth: Int?, maxHeight: Int?, fallback: Int): SquareAtBottom {
            val w = maxWidth ?: maxHeight ?: fallback
            val h = maxHeight ?: w
            val side = minOf(w, h)
            return SquareAtBottom(w, h, side, (w - side) / 2, h - side)
        }
    }
}

/**
 * Each living monster's drop and tap target is its whole column of the monster panel (the panel's full height across its
 * tile's width), not just its art, so a monster is easy to hit (the user, 2026-11-22). Swift twin: `MonsterColumns`.
 */
object MonsterColumns {
    data class Column(val index: Int, val minX: Float, val maxX: Float)

    /**
     * The monster whose column holds ([x], [y]): [y] within the panel ([top]…[bottom]), [x] within a column, or in a gap
     * between columns no wider than [gap] (the nearer column). Null outside the panel.
     */
    fun hit(x: Float, y: Float, columns: List<Column>, top: Float, bottom: Float, gap: Float = 12f): Int? {
        if (y < top || y > bottom || columns.isEmpty()) return null
        columns.firstOrNull { x >= it.minX && x <= it.maxX }?.let { return it.index }
        val nearest = columns.minBy { distance(x, it) }
        return if (distance(x, nearest) <= gap) nearest.index else null
    }

    private fun distance(x: Float, c: Column) = if (x < c.minX) c.minX - x else x - c.maxX
}
