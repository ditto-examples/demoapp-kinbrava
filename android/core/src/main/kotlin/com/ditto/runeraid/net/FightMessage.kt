package com.ditto.runeraid.net

import com.ditto.runeraid.rules.arg
import com.ditto.runeraid.rules.rule
import kotlinx.serialization.Serializable

/** Which rows the fight screen's Message card shows, and the label for a player in feed lines. Pure and unit tested. Swift twin: `FightMessage.swift` in RRFormat (same vectors). */
enum class FightMessageRow { WARNING, HEAL_CATCH, OTHER }

/** Priority: monster warning, then heal catch, then the latest other message; at most 2 rows. */
fun fightMessageRows(warning: Boolean, healCatch: Boolean, other: Boolean): List<FightMessageRow> = buildList {
    if (warning) add(FightMessageRow.WARNING)
    if (healCatch) add(FightMessageRow.HEAL_CATCH)
    if (other) add(FightMessageRow.OTHER)
}.take(2)

/**
 * The Message card's fixed size (the user, 2026-11-22): exactly two text lines at the default font scale, in dp. A
 * warning is one line with a compact INTERRUPT [INTERRUPT_HEIGHT] tall that reaches into the line's margins. Swift twin:
 * `FightMessage.Layout`.
 */
object FightMessageLayout {
    const val FIRST_LINE = 24
    const val SECOND_LINE = 20
    const val GAP = 2
    /** Top and bottom, clear of the frame's border. */
    const val INSET = 8
    const val INTERRUPT_HEIGHT = 32
    /** The card at the default font scale: about 62 (it was 92 with a two-line first row). */
    val cardHeight: Int get() = INSET + FIRST_LINE + GAP + SECOND_LINE + INSET
}

object PlayerLabel {
    /** Trimmed name if not empty, else trimmed class title if not empty, else "Hero". */
    fun name(name: String?, classTitle: String?): String =
        name?.trim()?.takeIf { it.isNotEmpty() } ?: classTitle?.trim()?.takeIf { it.isNotEmpty() } ?: "Hero"

    /**
     * The one class-name fallback for player labels (party frames, results rows, messages, potion takers): the
     * catalog's class name, else the class id with its first letter capitalised. Swift twin: `PlayerLabel.classTitle`.
     */
    fun classTitle(classId: String, catalogName: String?): String =
        catalogName?.trim()?.takeIf { it.isNotEmpty() } ?: classId.replaceFirstChar { it.uppercase() }
}

/**
 * The Message card's line for a Healed message. The rules report the HP a heal actually restored, so a party heal
 * (Holy Nova) or a caught heal on a hero already at full HP arrives as 0: that heal has no line (never "Healed +0").
 * Swift twin: `HealLine` in RRFormat (same vectors).
 */
object HealLine {
    enum class Quality { NONE, CAUGHT, PERFECT, MISSED }

    /** "Healed +36 · PERFECT" (on you) or "Your heal on Mira: +21 · missed"; null when [amount] is 0. */
    fun text(amount: Int, onYou: Boolean, targetName: String, quality: Quality): String? {
        if (amount <= 0) return null
        val tail = when (quality) {
            Quality.PERFECT -> " · PERFECT"
            Quality.MISSED -> " · missed"
            else -> ""
        }
        val plus = "+${com.ditto.runeraid.rules.NumberText.grouped(amount)}"
        return if (onYou) "Healed $plus$tail" else "Your heal on $targetName: $plus$tail"
    }
}

/**
 * The heal catch's timing: the marker runs across the window; tapping (or swiping up) in the gold zone is best. Accuracy
 * `1 − |progress − 0.6| / 0.5`, floored at 0; a tap after the window (or none) is a miss (the host lands the 30 % heal).
 * Twin of RRFormat's `HealCatchGrade` (same vectors).
 */
object HealCatchGrade {
    /** Where the marker is perfect, as a share of the window. */
    val SWEET: Float = rule("catchSweet")

    @Serializable private data class Grade(val success: Boolean, val accuracy: Float)

    /** How far the marker has run at [nowMs] (elapsedRealtime): 0 at the prompt, 1 when the window closes. */
    fun progress(pending: PendingCatch, nowMs: Long): Float =
        (nowMs - pending.receivedAtMs).toFloat() / maxOf(1, pending.windowMs)

    /** A tap at [progress]: (caught, accuracy); a miss once the window has closed. */
    fun answer(progress: Float): Pair<Boolean, Float> {
        if (!progress.isFinite()) return false to 0f
        val grade = rule<Grade>("catchGrade", "progress" arg progress)
        return grade.success to grade.accuracy
    }
}

/**
 * The TREASURE row on a Treasure room's results (phones). A taken potion stays in the row, labelled with its taker, so a
 * player sees their own claim land; the header shows the belt. Swift twin: `TreasureLabel` in RRFormat (same vectors).
 */
object TreasureLabel {
    /**
     * Who took a potion: null while it's on the floor, "YOU" for your own, else the taker's name ([PlayerLabel], class
     * fallback); "TAKEN" when the State doesn't say who ([takerSlot] null).
     */
    fun taker(claimed: Boolean, takerSlot: Int?, mySlot: Int?, takerName: String?, takerClass: String?): String? {
        if (!claimed) return null
        if (takerSlot == null) return "TAKEN"
        if (takerSlot == mySlot) return "YOU"
        return PlayerLabel.name(takerName, takerClass)
    }

    fun full(beltCount: Int, beltSlots: Int): Boolean = beltCount >= beltSlots

    /**
     * A taken potion is yours by seat ([takerSlot] == [mySlot]), never by its label: a teammate whose hero is named
     * "You" gets a "YOU"-looking label but not your green highlight.
     */
    fun mine(claimed: Boolean, takerSlot: Int?, mySlot: Int?): Boolean = claimed && takerSlot != null && takerSlot == mySlot

    /**
     * The row's line when no potion is listed: "ALL POTIONS TAKEN" once the raid State has arrived; before it (a phone
     * that rejoins during the results gets the RoomResults first), nothing is known yet: "…".
     */
    fun emptyLine(stateArrived: Boolean): String = if (stateArrived) "ALL POTIONS TAKEN" else "…"

    /** "BELT 2/4 · TAP ONE · +50", or "BELT 4/4 · FULL". */
    fun header(beltCount: Int, beltSlots: Int): String {
        val n = com.ditto.runeraid.rules.NumberText
        val belt = "BELT ${n.grouped(minOf(beltCount, beltSlots))}/${n.grouped(beltSlots)}"
        return if (full(beltCount, beltSlots)) "$belt · FULL" else "$belt · TAP ONE · +50"
    }
}

/**
 * Which finished gesture on the heal catch (the Message card, or the results strip) catches: a tap (never moved past
 * [slopPx] from the down) or a drag that ends more than [swipePx] up ([dyPx] < −[swipePx]); a sideways or downward drag
 * doesn't. iOS gets the same rule from `onTapGesture` + `DragGesture(minimumDistance: 20)` ending `translation.height < -30`.
 */
object HealCatchGesture {
    fun catches(maxMovePx: Float, dyPx: Float, slopPx: Float, swipePx: Float): Boolean = maxMovePx <= slopPx || dyPx < -swipePx
}
