package com.ditto.runeraid.android

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import com.ditto.runeraid.net.FightDrop
import com.ditto.runeraid.net.MonsterColumns
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.canDropOnYou
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CardTarget
import com.ditto.runeraid.rules.HeroLife

// The fight's event-time state (Task 5 of the Android fight-performance plan): where the drop targets are (FightFrames,
// plain fields, no snapshot state) and what a tap, drag or drop acts on (FightInputs, FightActions). The panels recompose
// only for what they show; the callbacks are created once and read the latest State when the finger lifts, so a card
// dropped in the same frame as a State (a monster died, a teammate moved) hits the current target, never a stale one.

/** Bounds in root pixels (position in root and size, as the drop test has always used: not clipped). */
internal fun LayoutCoordinates.rootBounds(): Rect {
    val p = positionInRoot()
    return Rect(p.x, p.y, p.x + size.width, p.y + size.height)
}

/**
 * One drop target's place: the node's [LayoutCoordinates] from `onPlaced` (a plain field, so a layout pass writes no
 * snapshot state), read as root bounds only when a finger needs it. [fixed] stands in for the coordinates in unit tests.
 */
internal class FrameSlot {
    var coords: LayoutCoordinates? = null
    var fixed: Rect? = null
    fun rect(): Rect? = fixed ?: coords?.takeIf { it.isAttached }?.rootBounds()
    fun clear() { coords = null; fixed = null }
}

/** Frames by key (a monster's index, a hero's slot, a card's wire id, a belt potion's item id). */
internal class FrameMap {
    private val slots = HashMap<Int, FrameSlot>()
    fun slot(key: Int): FrameSlot = slots.getOrPut(key) { FrameSlot() }
    fun place(key: Int, coords: LayoutCoordinates) { slot(key).coords = coords }
    operator fun get(key: Int): Rect? = slots[key]?.rect()
}

/** Where the fight's pieces are on screen, for drops and the bot's finger. Nothing here is snapshot state. */
internal class FightFrames {
    val monsters = FrameMap()
    val heroes = FrameMap()
    val cards = FrameMap()
    val belt = FrameMap()
    val monsterRow = FrameSlot()
    val monsterPanel = FrameSlot()
    val catch = FrameSlot()
    val interrupt = FrameSlot()
    /** The fight's own box (the bot finger is drawn in it). */
    val battle = FrameSlot()
}

/**
 * What the fight's callbacks read when they run: the latest [TableClient.UiState] (the reader the screen collects, so
 * it always holds the newest State, the `rememberUpdatedState` pattern) and the picks. Created once per fight screen.
 */
internal class FightInputs(
    private val state: State<TableClient.UiState>,
    /** The picked card (wire id), `rememberSaveable` in BattleContent. */
    val selected: MutableState<Int?>,
    /** The picked belt potion (by slot), `rememberSaveable` in BattleContent. */
    val selectedBelt: MutableState<Int?>,
    private val cardById: (Int) -> CardDef?,
) {
    /** Why a dropped card did nothing ("Heal: no teammate to help"), in the Message card until the next tap or drag. */
    val dropReason = mutableStateOf<String?>(null)
    /** Revive tapped with nobody down. */
    val reviveHint = mutableStateOf(false)
    /** The card being dragged (wire id), so the You card and the party light up for it. */
    val draggingCard = mutableStateOf<Int?>(null)
    /** A belt potion being dragged (by slot): the party and the You card light up, as for a picked one. */
    val draggingBelt = mutableStateOf<Int?>(null)

    val table: TableClient.UiState get() = state.value
    val raid: TableClient.RaidView? get() = state.value.raid
    val mates: List<TableClient.HeroView> get() = state.value.teammates
    val mySlot: Int? get() = state.value.mySlot
    val me: TableClient.HeroView? get() = state.value.me
    val selectedCard: CardDef? get() = selected.value?.let(cardById)
    fun card(wireId: Int): CardDef? = cardById(wireId)
}

/** Where the fight's actions go (the [TableClient] in the app; a recorder in tests). */
internal interface FightSink {
    fun cast(card: CardDef, monster: Int? = null, heroSlot: Int? = null)
    fun useItem(itemWireId: Int, heroSlot: Int?)
}

/**
 * The fight's taps, drags and drops: today's rules (FightDrop, MonsterColumns), each reading [inputs] and [frames] at
 * event time. One instance per fight screen, so the lambdas built on it never change and never go stale.
 */
internal class FightActions(
    private val inputs: FightInputs,
    private val frames: FightFrames,
    private val sink: FightSink,
    /** Screen density (px per dp), for the column gap. */
    var density: Float,
) {
    /** The party card or the You card under [p] (root px), if any. */
    fun heroUnder(p: Offset): TableClient.HeroView? =
        inputs.raid?.heroes?.firstOrNull { frames.heroes[it.slot]?.contains(p) == true }

    /**
     * Whether a support card can be played on [h] (the same rule as picking them with a tap, [FightDrop.heroAccepts]): on
     * you the cards that go on yourself; on a teammate Revive and Heal also go on a knocked-down one.
     */
    fun accepts(card: CardDef, h: TableClient.HeroView): Boolean =
        FightDrop.heroAccepts(card.target.balanceName, isMe = h.slot == inputs.mySlot, up = h.life == HeroLife.UP,
            unconscious = h.life == HeroLife.UNCONSCIOUS, revive = card.revive, healCatch = card.healCatch)

    /**
     * The living monster whose column of the monster panel is under [p] (root px): its whole column, top to bottom, not
     * just its art ([MonsterColumns]), so monsters are easy to hit.
     */
    fun monsterUnder(p: Offset): Int? {
        val columns = inputs.raid?.monsters.orEmpty().filter { it.alive }.mapNotNull { m ->
            frames.monsters[m.index]?.let { MonsterColumns.Column(m.index, it.left, it.right) }
        }
        val panel = frames.monsterPanel.rect() ?: Rect.Zero
        return MonsterColumns.hit(p.x, p.y, columns, panel.top, panel.bottom, gap = 12f * density)
    }

    /** [x] (root px) as a share of the monster row, 0…1; clamped to the row in the wide layout. */
    fun rowFraction(x: Float): Float {
        val row = frames.monsterRow.rect() ?: Rect.Zero
        return if (row.width > 0f) ((x - row.left) / row.width).coerceIn(0f, 1f) else 0.5f
    }

    /**
     * A card released at [p] (root px; unspecified for the accessibility action): attacks go to the monster dropped on,
     * else the one under the finger's place across the row; teammate cards need a pick unless there's one teammate, and
     * with nobody to give one to the Message card says why; self cards just go.
     */
    fun release(card: CardDef, p: Offset) {
        val living = inputs.raid?.monsters?.filter { it.alive }.orEmpty()
        when {
            card.isAttack -> {
                val x = if (p.isSpecified) rowFraction(p.x) else 0.5f
                val index = if (living.isEmpty() || card.targetsAll) null
                else (if (p.isSpecified) monsterUnder(p) else null) ?: living[(x * living.size).toInt().coerceIn(0, living.size - 1)].index
                sink.cast(card, monster = index)
            }
            card.target == CardTarget.ALLY -> {
                val eligible = inputs.mates.filter { if (card.revive) it.down else !it.down }
                when {
                    eligible.size == 1 -> sink.cast(card, heroSlot = eligible[0].slot)
                    eligible.isEmpty() -> inputs.dropReason.value = if (card.revive) "Revive: nobody is knocked down" else "${card.name}: no teammate to help"
                    else -> inputs.selected.value = card.wireId
                }
            }
            else -> sink.cast(card)
        }
    }

    /**
     * A card let go (FightDrop: today's rules, with the You card as one more hero): a support card dropped on a party card
     * or the You card is played on them if it can be; otherwise dropped on a monster, dragged up past the line or flicked
     * up releases it. A support card let go over a monster goes on you when the rules allow it; an ally card keeps
     * today's rule.
     */
    fun drop(card: CardDef, p: Offset, draggedUp: Boolean) {
        if (inputs.me?.down == true) return
        val hero = if (!card.isAttack && p.isSpecified) heroUnder(p) else null
        val overMonster = p.isSpecified && monsterUnder(p) != null
        when (FightDrop.outcome(card.isAttack, overHero = hero != null, heroAccepts = hero?.let { accepts(card, it) } ?: false,
            overLivingMonster = overMonster, draggedUp = draggedUp)) {
            FightDrop.OnHero -> { sink.cast(card, heroSlot = if (hero!!.slot == inputs.mySlot) null else hero.slot); inputs.selected.value = null }
            FightDrop.Release -> {
                val target = card.target.balanceName
                if (!card.isAttack && overMonster &&
                    FightDrop.result(target, FightDrop.selfLegal(target), FightDrop.Zone.Monster) == FightDrop.Result.CastOnYou) {
                    sink.cast(card); inputs.selected.value = null
                } else release(card, p)
            }
            FightDrop.Refuse, FightDrop.Nothing -> {}
        }
    }

    /** Whether a card let go at [p] lands on a target (CastableCard's `dropTarget`). */
    fun dropTarget(card: CardDef, p: Offset): Boolean =
        if (card.isAttack) monsterUnder(p) != null else heroUnder(p) != null || monsterUnder(p) != null

    /** A party card or the You card tapped: the picked potion or card goes on them. */
    fun tapHero(slot: Int) {
        val b = inputs.selectedBelt.value
        val belt = inputs.raid?.belt.orEmpty()
        if (b != null && b < belt.size) { sink.useItem(belt[b], slot); inputs.selectedBelt.value = null; return }
        val card = inputs.selectedCard ?: return
        if (card.isAttack) return
        // Only cards that go on yourself are played on the You card.
        if (slot == inputs.mySlot && !canDropOnYou(card.target.balanceName)) return
        sink.cast(card, heroSlot = if (slot == inputs.mySlot) null else slot)
        inputs.selected.value = null
    }

    /** A monster tile tapped: the picked attack goes at it if it's still alive. */
    fun tapMonster(index: Int) {
        val card = inputs.selectedCard ?: return
        val alive = inputs.raid?.monsters?.firstOrNull { it.index == index }?.alive == true
        if (card.isAttack && alive) { sink.cast(card, monster = index); inputs.selected.value = null }
    }

    /** A tap anywhere in the monster panel ([local] in the panel's px): the picked attack goes at that column's monster. */
    fun tapPanel(local: Offset) {
        val card = inputs.selectedCard ?: return
        if (!card.isAttack) return
        val panel = frames.monsterPanel.rect() ?: Rect.Zero
        monsterUnder(local + panel.topLeft)?.let { sink.cast(card, monster = it); inputs.selected.value = null }
    }

    /** A hand card tapped: pick it (or put it back); Revive with nobody down says so instead. */
    fun tapCard(card: CardDef) {
        if (inputs.me?.down == true) return
        inputs.dropReason.value = null
        if (card.revive && inputs.mates.none { it.down }) { inputs.reviveHint.value = true; inputs.selected.value = null }
        else { inputs.reviveHint.value = false; inputs.selected.value = if (inputs.selected.value == card.wireId) null else card.wireId }
    }

    /** A belt potion tapped: pick it (or put it back). */
    fun tapBelt(slot: Int) {
        inputs.selectedBelt.value = if (inputs.selectedBelt.value == slot) null else slot
        inputs.selected.value = null
        inputs.dropReason.value = null
    }

    /** A belt potion let go at [p] (root px): on the party card or the You card under it. */
    fun dropBelt(itemWireId: Int, p: Offset) {
        heroUnder(p)?.let { sink.useItem(itemWireId, it.slot) }
    }
}
