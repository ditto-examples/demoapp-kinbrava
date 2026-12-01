package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.net.ArenaOpponent
import com.ditto.runeraid.net.ArenaTeammate
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardText
import com.ditto.runeraid.rules.NumberText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Serializable
enum class CocosReplayPhase { WAITING, CONNECTING, COUNTDOWN, LIVE, FINISHED }

/** A rectangle in dp, with x/y measured from the top-left of the safe content viewport. */
@Serializable
data class CocosReplayRect(val x: Int, val y: Int, val w: Int, val h: Int) {
    val right: Int get() = x + w
    val bottom: Int get() = y + h
}

/** Component geometry is calculated with the production Compose rules before a snapshot crosses JNI. */
@Serializable
data class CocosReplayOpponentGeometry(
    val hit: CocosReplayRect,
    val card: CocosReplayRect,
    val portrait: CocosReplayRect,
    val text: CocosReplayRect,
    val name: CocosReplayRect,
    val classTitle: CocosReplayRect,
    val weakness: CocosReplayRect,
    val hp: CocosReplayRect,
    val hpBar: CocosReplayRect,
    val hpText: CocosReplayRect,
    val incoming: CocosReplayRect,
    val compact: Boolean,
    val large: Boolean,
)

@Serializable
data class CocosReplayPartyGeometry(
    val member: CocosReplayRect,
    val portrait: CocosReplayRect,
    val content: CocosReplayRect,
    val name: CocosReplayRect,
    val classTitle: CocosReplayRect,
    val chips: CocosReplayRect?,
    val hpBar: CocosReplayRect,
    val hpText: CocosReplayRect,
    val powerLabel: CocosReplayRect,
    val powerNumbers: CocosReplayRect,
    val powerPips: CocosReplayRect,
    val roomy: Boolean,
    val chipsLine: Boolean,
)

@Serializable
data class CocosReplayCardGeometry(
    val bounds: CocosReplayRect,
    val art: CocosReplayRect,
    val picture: CocosReplayRect,
    val name: CocosReplayRect,
    val summary: CocosReplayRect,
    val cost: CocosReplayRect,
    val tag: CocosReplayRect,
)

@Serializable
data class CocosReplayViewport(
    val widthDp: Int,
    val heightDp: Int,
    /** Uncapped shell/result scale; the live duel uses [fontScale] and its Message card uses [messageScale]. */
    val rawFontScale: Float,
    val fontScale: Float,
    val messageScale: Float,
    val tight: Boolean,
    val fillWidth: Boolean,
) {
    val short: Boolean get() = wide && tight
    internal val wide: Boolean get() = widthDp >= 600 && widthDp >= heightDp * 0.85f

    companion object {
        const val MESSAGE_FONT_SCALE_MAX = 1.15f
        const val DUEL_FONT_SCALE_MAX = 1.3f

        fun fromPixels(widthPx: Int, heightPx: Int, density: Float, fontScale: Float): CocosReplayViewport =
            fromPixels(widthPx, heightPx, density, fontScale, null)

        /**
         * [smallestWidthDp] is the device's `smallestScreenWidthDp`, the same value the Compose Arena uses to decide
         * whether it is a tablet. Pass it whenever it is known; without it the window's own shortest side is used,
         * which agrees for a full-screen tablet and disagrees only in split-screen windows.
         */
        fun fromPixels(
            widthPx: Int,
            heightPx: Int,
            density: Float,
            fontScale: Float,
            smallestWidthDp: Int?,
        ): CocosReplayViewport {
            require(widthPx >= 0 && heightPx >= 0) { "Viewport pixels must be non-negative" }
            require(density > 0f && density.isFinite()) { "Viewport density must be finite and positive" }
            require(fontScale > 0f && fontScale.isFinite()) { "Font scale must be finite and positive" }
            val widthDp = (widthPx / density).toInt()
            val heightDp = (heightPx / density).toInt()
            val duelScale = fontScale.coerceAtMost(DUEL_FONT_SCALE_MAX)
            val wide = widthDp >= 600 && widthDp >= heightDp * 0.85f
            return CocosReplayViewport(
                widthDp = widthDp,
                heightDp = heightDp,
                rawFontScale = fontScale,
                fontScale = duelScale,
                messageScale = duelScale.coerceAtMost(MESSAGE_FONT_SCALE_MAX),
                tight = heightDp < if (wide) 520 else 720,
                fillWidth = (smallestWidthDp ?: minOf(widthDp, heightDp)) >= CocosArenaDuelLayout.TABLET_SW_DP,
            )
        }
    }
}

/**
 * Full-screen production-shell coordinates: 16 dp horizontal padding, 16 dp vertical padding (8 when short),
 * a 32 dp title row, then a 10 dp gap before the one-column duel. All rectangles use the safe viewport origin.
 */
@Serializable
data class CocosReplayLayout(
    val columnX: Int,
    val columnWidth: Int,
    val brandEmblem: CocosReplayRect,
    val brandWordmark: CocosReplayRect,
    val header: CocosReplayRect,
    val message: CocosReplayRect,
    val messageFirst: CocosReplayRect,
    val messageSecond: CocosReplayRect,
    val resultButton: CocosReplayRect,
    val backdrop: CocosReplayRect,
    val stageTitle: CocosReplayRect,
    val stageClock: CocosReplayRect,
    val opponent: CocosReplayOpponentGeometry,
    val hand: CocosReplayRect,
    val party: CocosReplayRect,
    val partyMember: CocosReplayPartyGeometry,
    val visiblePartySize: Int = 1,
    val cardMaxWidth: Int,
    val cardMaxHeight: Int,
    val large: Boolean,
)

@Serializable
data class CocosReplayOpponent(
    val name: String,
    val classTitle: String,
    val classStatus: String,
    val weaknessStatus: String,
    val portrait: String,
    val portraitColor: String,
    val hp: Int,
    val maxHp: Int,
    val hpText: String,
    val weakness: String,
    val glowing: Boolean,
    val knockedOut: Boolean,
    val shielded: Boolean,
    val incomingCard: String?,
    val incomingElement: String?,
    /** Fully formatted by Kotlin so C++ does not own card names or element presentation. */
    val incomingText: String?,
    val incomingVisible: Boolean,
)

@Serializable
enum class CocosEventKind { CAST, HIT, HEAL, SHIELD, BLOCK, KO, FAIL }

@Serializable
enum class CocosEventSide { LOCAL, OPPONENT }

/**
 * Authoritative presentation event emitted by Kotlin replay/session code and deduplicated by
 * strictly monotonic [seq] in C++. Gameplay timing never waits on these events.
 */
@Serializable
data class CocosPresentationEvent(
    val seq: Long,
    val kind: CocosEventKind,
    val actor: CocosEventSide,
    val target: CocosEventSide,
    val cardId: String? = null,
    val cardName: String? = null,
    val element: String? = null,
    val amount: Int = 0,
    val weakness: Boolean = false,
    val siphon: Boolean = false,
    val reflected: Int = 0,
    val knockedOut: Boolean = false,
    val label: String? = null,
)

@Serializable
data class CocosReplayChip(val text: String, val color: String)

@Serializable
data class CocosReplayLocal(
    val name: String,
    val displayName: String,
    val classTitle: String,
    val portrait: String,
    val portraitColor: String,
    val hp: Int,
    val maxHp: Int,
    val hpText: String,
    val power: Double,
    val maxPower: Int,
    val powerName: String,
    val powerLabel: String,
    val powerText: String,
    val powerColor: String,
    val chips: List<CocosReplayChip>,
    val shielded: Boolean = false,
    val knockedOut: Boolean = false,
)

@Serializable
data class CocosReplayCard(
    val id: String,
    val name: String,
    val art: String,
    val frame: String,
    val frameScale: Float,
    val frameLeft: Int,
    val frameTop: Int,
    val frameRight: Int,
    val frameBottom: Int,
    val banner: String,
    val cost: Int,
    val summary: String,
    val tag: String,
    val element: String?,
    val affordable: Boolean,
    val glowMatch: Boolean,
    val attack: Boolean = true,
    val geometry: CocosReplayCardGeometry,
)

/** One immutable, complete Cocos render input. No mutable controller or rule object crosses into C++. */
@Serializable
data class CocosExtraOpponent(val person: CocosReplayOpponent, val geometry: CocosReplayOpponentGeometry)

@Serializable
data class CocosTeammate(val person: CocosReplayLocal, val geometry: CocosReplayPartyGeometry)

@Serializable
data class CocosReplaySnapshot(
    val id: String,
    val phase: CocosReplayPhase,
    val elapsedMs: Long,
    val countdownSeconds: Int,
    val clock: String,
    val stageName: String,
    val stageTitle: String,
    val stageAsset: String,
    val header: String = "ARENA PVP · NO HOST",
    val buttonText: String? = null,
    val interactive: Boolean = false,
    val message: List<String>,
    /** Hex RRGGBB, without '#'. */
    val messageAccent: String,
    val messageFirstColor: String,
    val messageFirst: String,
    val result: String?,
    val resultDetail: String?,
    val revision: Long,
    val viewport: CocosReplayViewport,
    val layout: CocosReplayLayout,
    val opponent: CocosReplayOpponent,
    val local: CocosReplayLocal,
    val hand: List<CocosReplayCard>,
    val reducedEffects: Boolean = false,
    val otherOpponents: List<CocosExtraOpponent> = emptyList(),
    val teammates: List<CocosTeammate> = emptyList(),
    val prize: CocosArenaPrize? = null,
    val events: List<CocosPresentationEvent> = emptyList(),
)

/** Stable field order and explicit null/default fields make snapshots straightforward for the C++ JSON reader. */
object CocosReplayJson {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
    }

    @JvmStatic
    fun encode(snapshot: CocosReplaySnapshot): String =
        json.encodeToString(CocosReplaySnapshot.serializer(), snapshot)

    @JvmStatic
    fun decode(text: String): CocosReplaySnapshot =
        json.decodeFromString(CocosReplaySnapshot.serializer(), text)
}

internal data class CocosReplayFeedback(
    val text: String,
    val good: Boolean,
    val combo: Boolean,
    val seq: Long,
    val hitTaken: Boolean,
)

internal data class CocosArenaSideConfig(
    val name: String,
    val classId: String,
    val portraitId: Int,
)

internal data class CocosReplayState(
    val phase: CocosReplayPhase,
    val elapsedMs: Long,
    val countdownSeconds: Int,
    val local: ArenaHeroView,
    val opponent: ArenaHeroView,
    val incomingCard: String? = null,
    val incomingAtMs: Long = 0,
    val incomingVisible: Boolean = false,
    val lastResult: CocosReplayFeedback? = null,
    val lastHitTaken: CocosReplayFeedback? = null,
    val result: ArenaResult? = null,
    val id: String = ArenaReplay.ID,
    val matchId: String? = null,
    val stage: CocosArenaStage = CocosArenaAssets.replayStage,
    val localSide: CocosArenaSideConfig = CocosArenaSideConfig(
        ArenaReplay.LOCAL_NAME,
        ArenaReplay.LOCAL_CLASS_ID,
        ArenaReplay.LOCAL_PORTRAIT_ID,
    ),
    val opponentSide: CocosArenaSideConfig = CocosArenaSideConfig(
        ArenaReplay.OPPONENT_NAME,
        ArenaReplay.OPPONENT_CLASS_ID,
        ArenaReplay.OPPONENT_PORTRAIT_ID,
    ),
    val header: String = "ARENA PVP · NO HOST",
    val interactive: Boolean = false,
    val otherOpponents: List<ArenaOpponent> = emptyList(),
    val teammates: List<ArenaTeammate> = emptyList(),
    val prize: CocosArenaPrize? = null,
    val events: List<CocosPresentationEvent> = emptyList(),
)

internal fun ArenaOpponent.asHeroView() = ArenaHeroView(
    hp = hp, maxHp = maxOf(1, maxHp), powerMilli = 0, hand = emptyList(),
    weakness = glow ?: Element.PHYSICAL, glowing = glow != null, shielded = shielded, knockedOut = knockedOut,
)

internal object CocosReplaySnapshotFactory {
    private const val MESSAGE_AMBER = "E0A13B"
    private const val GOLD = "FFD75E"
    private const val WARN = "FF7A45"

    fun create(
        state: CocosReplayState,
        viewport: CocosReplayViewport,
        selected: Boolean,
        revision: Long,
        balance: Balance,
        reducedEffects: Boolean = false,
    ): CocosReplaySnapshot {
        val stage = state.stage
        val newest = newest(state.lastHitTaken, state.lastResult)
        val detail = state.result?.let {
            "You ${NumberText.grouped(state.local.hp)}/${NumberText.grouped(state.local.maxHp)} HP · " +
                "${state.opponentSide.name} ${NumberText.grouped(state.opponent.hp)}/" +
                "${NumberText.grouped(state.opponent.maxHp)} HP"
        }
        val messagePhase = when (state.phase) {
            CocosReplayPhase.WAITING -> CocosArenaMessagePhase.WAITING
            CocosReplayPhase.CONNECTING -> CocosArenaMessagePhase.CONNECTING
            CocosReplayPhase.COUNTDOWN -> CocosArenaMessagePhase.COUNTDOWN
            CocosReplayPhase.LIVE -> CocosArenaMessagePhase.LIVE
            CocosReplayPhase.FINISHED -> when (state.result) {
                ArenaResult.WIN -> CocosArenaMessagePhase.WON
                ArenaResult.LOSE -> CocosArenaMessagePhase.LOST
                ArenaResult.DRAW, null -> CocosArenaMessagePhase.DRAW
            }
        }
        val message = CocosArenaMessage.lines(
            phase = messagePhase,
            stage = stage,
            countdownS = state.countdownSeconds,
            opponentName = state.opponentSide.name,
            lastLine = newest?.text,
            matchId = state.matchId,
            detail = detail,
            selected = selected,
        )
        val incoming = state.incomingCard?.let(balance::card)
        val power = state.local.powerMilli / 1000.0
        val opponentCount = state.otherOpponents.size + 1
        val partySize = state.teammates.size + 1
        val shell = layout(viewport, state.phase, partySize, opponentCount)

        fun opponent(side: CocosArenaSideConfig, hero: ArenaHeroView, incoming: CardDef?, warning: Boolean = false): CocosReplayOpponent {
            val className = balance.heroClass(side.classId).name
            return CocosReplayOpponent(
                name = side.name,
                classTitle = className,
                classStatus = className + if (hero.shielded) " · SHIELDED" else "",
                weaknessStatus = when {
                    hero.glowing -> "WEAK: ${hero.weakness.name} ×3"
                    hero.knockedOut -> "KNOCKED OUT"
                    else -> "no weakness showing"
                },
                portrait = CocosArenaAssets.portrait(side.portraitId),
                portraitColor = CocosArenaAssets.portraitColor(side.portraitId),
                hp = hero.hp,
                maxHp = hero.maxHp,
                hpText = "${NumberText.grouped(hero.hp)} / ${NumberText.grouped(hero.maxHp)} HP",
                weakness = hero.weakness.name.lowercase(),
                glowing = hero.glowing,
                knockedOut = hero.knockedOut,
                shielded = hero.shielded,
                incomingCard = incoming?.id,
                incomingElement = incoming?.element?.name?.lowercase(),
                incomingText = incoming?.let { card ->
                    "INCOMING! ${card.name}" + card.element?.let {
                        " (${it.name.lowercase().replaceFirstChar(Char::uppercase)})"
                    }.orEmpty()
                },
                incomingVisible = warning,
            )
        }
        fun partyMember(side: CocosArenaSideConfig, hero: ArenaHeroView, mine: Boolean): CocosReplayLocal {
            val localClass = balance.heroClass(side.classId)
            val power = hero.powerMilli / 1000.0
            return CocosReplayLocal(
                name = side.name,
                displayName = if (mine) "${side.name} (you)" else side.name,
                classTitle = localClass.name,
                portrait = CocosArenaAssets.portrait(side.portraitId),
                portraitColor = CocosArenaAssets.portraitColor(side.portraitId),
                hp = hero.hp,
                maxHp = hero.maxHp,
                hpText = "${NumberText.grouped(hero.hp)} / ${NumberText.grouped(hero.maxHp)} HP",
                power = power,
                maxPower = balance.power.max,
                powerName = localClass.powerName,
                powerLabel = localClass.powerName.uppercase(),
                powerText = "${power.toInt()} / ${balance.power.max}",
                powerColor = CocosArenaAssets.powerColor(side.classId),
                chips = chips(hero),
                shielded = hero.shielded,
                knockedOut = hero.knockedOut,
            )
        }
        var memberBottom = shell.partyMember.member.y - 6
        val teammates = state.teammates.takeLast(shell.visiblePartySize - 1).asReversed().map { mate ->
            val geometry = partyGeometry(shell.party, shell.large, viewport.fontScale, shell.visiblePartySize, false, memberBottom)
            memberBottom = geometry.member.y - 6
            val side = CocosArenaSideConfig(mate.name, mate.classId, mate.portraitId)
            val hero = ArenaHeroView(mate.hp, mate.maxHp, mate.powerMilli, emptyList(), Element.PHYSICAL, false, false)
            CocosTeammate(partyMember(side, hero, false), geometry)
        }.asReversed()
        val hand = if (state.phase != CocosReplayPhase.LIVE) emptyList() else {
            state.local.hand.mapIndexedNotNull { index, wireId ->
                balance.cardByWireId(wireId)?.let { card ->
                    val style = CocosArenaAssets.frameStyle(card.element)
                    val geometry = cardGeometry(shell, index, state.local.hand.size, viewport.fontScale, style)
                    CocosReplayCard(
                        id = card.id,
                        name = card.name,
                        art = CocosArenaAssets.card(card.id),
                        frame = CocosArenaAssets.frame(card.element),
                        frameScale = CocosArenaAssets.frameScale(geometry.bounds.w.toFloat(), geometry.bounds.h.toFloat()),
                        frameLeft = style.left,
                        frameTop = style.top,
                        frameRight = style.right,
                        frameBottom = style.bottom,
                        banner = style.banner,
                        cost = card.cost,
                        summary = CardText.summary(card, balance.heal),
                        tag = CocosArenaAssets.tag(card),
                        element = card.element?.name?.lowercase(),
                        affordable = card.cost <= power + 0.001,
                        glowMatch = card.element != null && state.opponent.glowing &&
                            state.opponent.weakness == card.element,
                        attack = card.isAttack,
                        geometry = geometry,
                    )
                }
            }
        }
        val buttonText = when (state.phase) {
            CocosReplayPhase.WAITING, CocosReplayPhase.CONNECTING -> "Cancel"
            CocosReplayPhase.FINISHED -> "Back to the lobby"
            CocosReplayPhase.COUNTDOWN, CocosReplayPhase.LIVE -> null
        }
        return CocosReplaySnapshot(
            id = state.id,
            phase = state.phase,
            elapsedMs = state.elapsedMs,
            countdownSeconds = state.countdownSeconds,
            clock = clock(state, balance),
            stageName = stage.name,
            stageTitle = stage.name.uppercase(),
            stageAsset = stage.asset,
            header = state.header,
            buttonText = buttonText,
            interactive = state.interactive && state.phase == CocosReplayPhase.LIVE,
            message = message,
            messageAccent = when (state.phase) {
                CocosReplayPhase.WAITING, CocosReplayPhase.CONNECTING, CocosReplayPhase.LIVE -> MESSAGE_AMBER
                CocosReplayPhase.COUNTDOWN -> GOLD
                CocosReplayPhase.FINISHED -> when (state.result) {
                    ArenaResult.WIN -> GOLD
                    ArenaResult.LOSE -> WARN
                    ArenaResult.DRAW, null -> MESSAGE_AMBER
                }
            },
            messageFirstColor = when (state.phase) {
                CocosReplayPhase.WAITING, CocosReplayPhase.CONNECTING, CocosReplayPhase.COUNTDOWN -> GOLD
                CocosReplayPhase.LIVE -> when {
                    newest == null -> "B9AED0"
                    newest === state.lastHitTaken -> WARN
                    newest.good -> GOLD
                    else -> WARN
                }
                CocosReplayPhase.FINISHED -> when (state.result) {
                    ArenaResult.WIN -> GOLD
                    ArenaResult.LOSE -> WARN
                    ArenaResult.DRAW, null -> "F2EAD8"
                }
            },
            messageFirst = message.firstOrNull().orEmpty(),
            result = state.result?.name,
            resultDetail = detail,
            prize = state.prize.takeIf { state.phase == CocosReplayPhase.FINISHED },
            revision = revision,
            viewport = viewport,
            layout = shell,
            opponent = opponent(state.opponentSide, state.opponent, incoming, state.incomingVisible),
            local = partyMember(state.localSide, state.local, true),
            otherOpponents = state.otherOpponents.mapIndexed { index, extra ->
                val side = CocosArenaSideConfig(extra.name, extra.classId, extra.portraitId)
                CocosExtraOpponent(opponent(side, extra.asHeroView(), null),
                    opponentGeometry(shell.backdrop, shell.large && shell.backdrop.h >= 240, viewport.fontScale,
                        opponentCount, index + 1))
            },
            teammates = teammates,
            hand = hand,
            reducedEffects = reducedEffects,
            events = state.events,
        )
    }

    internal fun newest(hit: CocosReplayFeedback?, result: CocosReplayFeedback?): CocosReplayFeedback? = when {
        hit == null -> result
        result == null -> hit
        result.seq > hit.seq -> result
        else -> hit
    }

    private fun chips(view: ArenaHeroView): List<CocosReplayChip> = listOfNotNull(
        if (view.glowing) CocosReplayChip("WEAK: ${view.weakness.name}", elementColor(view.weakness)) else null,
        if (view.shielded) CocosReplayChip("SHIELD UP", GOLD) else null,
        if (view.reflecting) CocosReplayChip("TAUNT: reflecting", GOLD) else null,
        if (view.poisoned) CocosReplayChip("POISONED", WARN) else null,
        if (view.marked) CocosReplayChip("MARKED", WARN) else null,
    )

    private fun elementColor(element: com.ditto.runeraid.rules.Element): String = when (element) {
        com.ditto.runeraid.rules.Element.PHYSICAL -> "CCC7BD"
        com.ditto.runeraid.rules.Element.FIRE -> "FF613D"
        com.ditto.runeraid.rules.Element.ICE -> "73C7FF"
        com.ditto.runeraid.rules.Element.HOLY -> GOLD
        com.ditto.runeraid.rules.Element.POISON -> "73E066"
    }

    private fun clock(state: CocosReplayState, balance: Balance): String {
        if (state.phase == CocosReplayPhase.COUNTDOWN) return "0:00"
        val left = maxOf(
            0,
            ceil((balance.arena.matchMs - state.elapsedMs) / 1000.0).toInt(),
        )
        return "%d:%02d".format(left / 60, left % 60)
    }

    private fun layout(viewport: CocosReplayViewport, phase: CocosReplayPhase, partySize: Int, opponentCount: Int): CocosReplayLayout {
        val vertical = if (viewport.short) 8 else 16
        // The production shell's title row is the GameBrand: 36 dp tall, then a 10 dp gap before the duel column.
        val titleHeight = 36
        val titleGap = 10
        val duelX = 16
        val duelY = vertical + titleHeight + titleGap
        val duelWidth = (viewport.widthDp - 32).coerceAtLeast(0)
        val duelHeight = (viewport.heightDp - 2 * vertical - titleHeight - titleGap).coerceAtLeast(0)
        val duel = CocosArenaDuelLayout.of(
            widthDp = duelWidth,
            heightDp = duelHeight,
            messageScale = viewport.messageScale,
            fontScale = viewport.fontScale,
            tight = viewport.tight,
            partySize = partySize,
            fillWidth = viewport.fillWidth,
        )
        val duelColumnX = duelX + (duelWidth - duel.columnWidth) / 2
        val finished = phase == CocosReplayPhase.FINISHED
        // ArenaFinished fills the screen; only the live/countdown duel uses the centred, capped column.
        val columnX = if (finished) duelX else duelColumnX
        val columnWidth = if (finished) duelWidth else duel.columnWidth
        val messageY = if (finished) duelY + if (viewport.tight) 4 else 16 else duelY
        // MessageCardShell reserves 3 dp at the end and bottom for its drop shadow. Its text can shrink below 1.0,
        // but production's 24/20 dp rows cannot; the weighted backdrop absorbs the difference from ArenaLayout.
        val messageRowScale = viewport.messageScale.coerceAtLeast(1f)
        val messageHeight = (18 + 44 * messageRowScale).roundToInt()
        val message = CocosReplayRect(columnX, messageY, (columnWidth - 3).coerceAtLeast(0), messageHeight)
        val messageShellHeight = message.h + 3
        val backdrop = CocosReplayRect(
            duelColumnX,
            message.bottom + 3 + CocosArenaDuelLayout.GAP_DP,
            duel.columnWidth,
            (duel.split.backdrop + duel.split.message - messageShellHeight).coerceAtLeast(0),
        )
        val hand = CocosReplayRect(
            duelColumnX,
            backdrop.y + backdrop.h + CocosArenaDuelLayout.GAP_DP + duel.split.actions,
            duel.columnWidth,
            duel.split.hand,
        )
        val party = CocosReplayRect(
            duelColumnX,
            hand.y + hand.h + CocosArenaDuelLayout.GAP_DP,
            duel.columnWidth,
            duel.split.party,
        )
        // ViewThatFits tries the whole party, then drops teammates from the top until the stack fits.
        val visiblePartySize = (partySize downTo 2).firstOrNull { count ->
            val mine = partyGeometry(party, duel.large, viewport.fontScale, count)
            val mate = partyGeometry(party, duel.large, viewport.fontScale, count, mine = false)
            12 + mine.member.h + (count - 1) * (mate.member.h + 6) <= party.h
        } ?: 1
        val firstHeight = (24 * messageRowScale).roundToInt()
        val secondHeight = (20 * messageRowScale).roundToInt()
        return CocosReplayLayout(
            columnX = columnX,
            columnWidth = columnWidth,
            brandEmblem = CocosReplayRect(16, vertical, 30, 36),
            brandWordmark = CocosReplayRect(50, vertical, 100, 36),
            header = CocosReplayRect(158, vertical, (viewport.widthDp - 174).coerceAtLeast(0), 36),
            message = message,
            messageFirst = CocosReplayRect(message.x + 13, message.y + 8, (message.w - 26).coerceAtLeast(0), firstHeight),
            messageSecond = CocosReplayRect(
                message.x + 13,
                message.y + 8 + firstHeight + 2,
                (message.w - 26).coerceAtLeast(0),
                secondHeight,
            ),
            // C++ measures the Material-style button's intrinsic text width inside this available row.
            resultButton = CocosReplayRect(
                columnX,
                message.bottom + 3 + 12,
                columnWidth,
                40,
            ),
            backdrop = backdrop,
            stageTitle = CocosReplayRect(backdrop.x + 10, backdrop.y + 6, (backdrop.w - 100).coerceAtLeast(0), 26),
            stageClock = CocosReplayRect(backdrop.right - 74, backdrop.y + 6, 64, 28),
            opponent = opponentGeometry(backdrop, duel.large && backdrop.h >= 240, viewport.fontScale, opponentCount, 0),
            hand = hand,
            party = party,
            partyMember = partyGeometry(party, duel.large, viewport.fontScale, visiblePartySize),
            visiblePartySize = visiblePartySize,
            cardMaxWidth = duel.cardMaxWidth,
            cardMaxHeight = duel.cardMaxHeight,
            large = duel.large,
        )
    }

    private fun opponentGeometry(
        backdrop: CocosReplayRect,
        largeLayout: Boolean,
        fontScale: Float,
        count: Int,
        index: Int,
    ): CocosReplayOpponentGeometry {
        val narrowPair = count > 1 && backdrop.w < 560
        val compact = backdrop.h < 210 || narrowPair
        val large = largeLayout && !narrowPair
        val panelW = if (count == 1) min(backdrop.w - 24, if (large) 520 else 360).coerceAtLeast(0)
            else min((backdrop.w - 16 - 8 * (count - 1)) / count, if (large) 420 else 360).coerceAtLeast(0)
        val rowWidth = count * panelW + 8 * (count - 1)
        val padding = if (compact) 8 else if (large) 16 else 12
        val portraitSize = if (compact) 40 else if (large) 96 else 64
        val portraitBox = portraitSize + 12
        val nameHeight = ((if (compact) 14 else if (large) 22 else 16) * fontScale * 1.2f).roundToInt()
        val statusHeight = ((if (large) 15 else 12) * fontScale * 1.2f).roundToInt()
        val textHeight = nameHeight + 2 * statusHeight
        val cardH = maxOf(2 * padding + portraitBox, 2 * padding + textHeight)
        val gap = if (compact) 3 else 5
        val hpHeight = 30 // 4 dp vertical padding, a 10 dp bar and the 10 sp HP line.
        val card = CocosReplayRect(
            backdrop.x + (backdrop.w - rowWidth) / 2 + index * (panelW + 8),
            backdrop.bottom - (if (compact) 6 else 12) - cardH - gap - hpHeight,
            panelW,
            cardH,
        )
        val portrait = CocosReplayRect(
            card.x + padding + 6,
            card.y + (card.h - portraitSize) / 2,
            portraitSize,
            portraitSize,
        )
        val text = CocosReplayRect(
            card.x + padding + portraitBox + if (compact) 8 else 12,
            card.y + (card.h - textHeight) / 2,
            (card.right - padding - (card.x + padding + portraitBox + if (compact) 8 else 12)).coerceAtLeast(0),
            textHeight,
        )
        val hp = CocosReplayRect(card.x, card.bottom + gap, card.w, hpHeight)
        val hpBar = CocosReplayRect(hp.x + 8, hp.y + 4, (hp.w - 16).coerceAtLeast(0), 10)
        val hpText = CocosReplayRect(hp.x + 8, hp.y + 14, (hp.w - 16).coerceAtLeast(0), 16)
        return CocosReplayOpponentGeometry(
            hit = CocosReplayRect(card.x, card.y - 10, card.w, hp.bottom - card.y + 10),
            card = card,
            portrait = portrait,
            text = text,
            name = CocosReplayRect(text.x, text.y, text.w, nameHeight),
            classTitle = CocosReplayRect(text.x, text.y + nameHeight, text.w, statusHeight),
            weakness = CocosReplayRect(text.x, text.y + nameHeight + statusHeight, text.w, statusHeight),
            hp = hp,
            hpBar = hpBar,
            hpText = hpText,
            incoming = CocosReplayRect(card.x + 12, card.y - 10, (card.w - 24).coerceAtLeast(0), if (compact) 15 else 17),
            compact = compact,
            large = large,
        )
    }

    private fun partyGeometry(party: CocosReplayRect, large: Boolean, fontScale: Float, count: Int,
                              mine: Boolean = true, bottom: Int = party.bottom - 6): CocosReplayPartyGeometry {
        // ArenaPartyArea uses each member's share only to choose the layout. The one member then wraps its content and
        // is bottom-aligned inside the 6 dp content padding; it does not fill the whole party area.
        val share = ((party.h - 12 - 6 * (count - 1)) / count).coerceAtLeast(0)
        val roomy = share >= (if (large) 71f + 54f * fontScale else 57f + 50f * fontScale)
        val chipsLine = share >= (if (large) 74f + 72f * fontScale else 60f + 66f * fontScale)
        val horizontal = if (large) 18 else 14
        val vertical = if (large) 10 else if (roomy) 8 else 6
        val portraitSize = if (!mine) 34 else if (large) 72 else if (roomy) 52 else 40
        val gap = if (large) 14 else 10
        val nameHeight = ((if (!mine) 12 else if (large) 18 else 14) * fontScale * 1.2f).roundToInt()
        val chipsHeight = if (chipsLine) (10 * fontScale * 1.2f).roundToInt() else 0
        val hpHeight = max(if (large) 10 else 8, ((if (large) 13 else 11) * fontScale * 1.2f).roundToInt())
        val pipHeight = if (!mine) CocosArenaLayout.GAUGE_DP / 2 else if (large) CocosArenaDuelLayout.GAUGE_LARGE_DP else CocosArenaLayout.GAUGE_DP
        val powerHeaderHeight = (12 * fontScale * 1.2f).roundToInt()
        val powerHeight = if (roomy) powerHeaderHeight + 3 + pipHeight else max(pipHeight, powerHeaderHeight)
        val rows = 3 + if (chipsHeight > 0) 1 else 0
        val contentHeight = nameHeight + chipsHeight + hpHeight + powerHeight + 3 * (rows - 1)
        val rowContentHeight = max(portraitSize, contentHeight)
        val member = CocosReplayRect(
            party.x + 6,
            bottom - rowContentHeight - 2 * vertical,
            (party.w - 12).coerceAtLeast(0),
            rowContentHeight + 2 * vertical,
        )
        val row = CocosReplayRect(
            member.x + horizontal,
            member.y + vertical,
            (member.w - 2 * horizontal).coerceAtLeast(0),
            rowContentHeight,
        )
        val contentX = row.x + portraitSize + gap
        val contentW = (row.right - contentX).coerceAtLeast(0)
        val contentY = row.y + (row.h - contentHeight) / 2
        val content = CocosReplayRect(contentX, contentY, contentW, contentHeight.coerceAtLeast(0))
        val name = CocosReplayRect(contentX, contentY, contentW, nameHeight)
        val chips = if (chipsHeight > 0) CocosReplayRect(contentX, name.bottom + 3, contentW, chipsHeight) else null
        val hpY = (chips?.bottom ?: name.bottom) + 3
        val hpTextWidth = if (large) 100 else 84
        val hpText = CocosReplayRect(content.right - hpTextWidth, hpY, hpTextWidth.coerceAtMost(contentW), hpHeight)
        val hpBar = CocosReplayRect(contentX, hpY + (hpHeight - (if (large) 10 else 8)) / 2,
            (hpText.x - contentX - 8).coerceAtLeast(0), if (large) 10 else 8)
        val powerY = hpY + hpHeight + 3
        val powerLabel = CocosReplayRect(contentX, powerY, contentW, if (roomy) powerHeaderHeight else powerHeight)
        val powerNumbers = CocosReplayRect(content.right - 64, powerY, 64.coerceAtMost(contentW), powerLabel.h)
        val powerPips = if (roomy) {
            CocosReplayRect(contentX, powerLabel.bottom + 3, contentW, pipHeight)
        } else {
            CocosReplayRect(contentX + 64, powerY + (powerHeight - pipHeight) / 2,
                (contentW - 128).coerceAtLeast(0), pipHeight)
        }
        return CocosReplayPartyGeometry(
            member = member,
            portrait = CocosReplayRect(row.x, row.y + (row.h - portraitSize) / 2, portraitSize, portraitSize),
            content = content,
            name = name,
            classTitle = name,
            chips = chips,
            hpBar = hpBar,
            hpText = hpText,
            powerLabel = powerLabel,
            powerNumbers = powerNumbers,
            powerPips = powerPips,
            roomy = roomy,
            chipsLine = chipsLine,
        )
    }

    private fun cardGeometry(
        layout: CocosReplayLayout,
        index: Int,
        count: Int,
        fontScale: Float,
        style: CocosArenaFrameStyle,
    ): CocosReplayCardGeometry {
        val gap = CocosArenaDuelLayout.CARD_GAP_DP
        val slotW = if (count == 0) 0 else (layout.hand.w - gap * (count - 1)) / count
        val w = min(slotW, layout.cardMaxWidth).coerceAtLeast(0)
        val h = min(max(0, layout.hand.h - 12), layout.cardMaxHeight).coerceAtLeast(0)
        // Row(weight(fill = false), spacedBy(8), CenterHorizontally) centres the whole capped hand, not each card in a slot.
        val groupWidth = count * w + (count - 1).coerceAtLeast(0) * gap
        val groupX = layout.hand.x + (layout.hand.w - groupWidth) / 2
        val x = groupX + index * (w + gap)
        val y = layout.hand.y + 6 + (layout.hand.h - 12 - h) / 2
        val bounds = CocosReplayRect(x, y, w, h)
        val scale = CocosArenaAssets.frameScale(w.toFloat(), h.toFloat())
        val left = max(1, (style.left * scale - 3).roundToInt())
        val top = max(1, (style.top * scale - 3).roundToInt())
        val right = max(1, (style.right * scale - 3).roundToInt())
        val bottom = max(1, (style.bottom * scale - 3).roundToInt())
        val content = CocosReplayRect(x + left, y + top, (w - left - right).coerceAtLeast(0), (h - top - bottom).coerceAtLeast(0))
        val nameHeight = (11 * fontScale + 3).roundToInt()
        val rulesLines = if (layout.cardMaxHeight < 110) 2 else 3
        val summaryHeight = max(rulesLines * 10 + 4, (rulesLines * 10 * fontScale + 4).roundToInt())
        val art = CocosReplayRect(content.x, content.y, content.w, (content.h - nameHeight - summaryHeight - 6).coerceAtLeast(14))
        val name = CocosReplayRect(content.x, art.bottom + 3, content.w, nameHeight)
        val summary = CocosReplayRect(content.x, name.bottom + 3, content.w, summaryHeight)
        val tagHeight = (8 * fontScale + 4).roundToInt()
        return CocosReplayCardGeometry(
            bounds = bounds,
            art = art,
            picture = CocosReplayRect(art.x + 2, art.y + 2, (art.w - 4).coerceAtLeast(0), (art.h - 4).coerceAtLeast(0)),
            name = name,
            summary = summary,
            cost = CocosReplayRect(x - 5, y - 6, 25, 25),
            tag = CocosReplayRect(x, bounds.bottom + 5 - tagHeight, w, tagHeight),
        )
    }
}
