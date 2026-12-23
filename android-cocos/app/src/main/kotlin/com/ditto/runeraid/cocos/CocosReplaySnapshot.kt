package com.ditto.runeraid.cocos

import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.net.ArenaOpponent
import com.ditto.runeraid.net.ArenaTeammate
import com.ditto.runeraid.net.DuelFxInput
import com.ditto.runeraid.net.DuelHero
import com.ditto.runeraid.net.DuelTeams
import com.ditto.runeraid.tournament.TeamDuel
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
    /**
     * Task 5: the button under the duel while watching a tournament match (STOP WATCHING, Swift `TourneyWatchScreen`'s
     * `stop`), full width below the column; the duel above is shortened by its height and an 8 dp gap. Null: none (the Arena).
     */
    val footer: CocosReplayRect? = null,
)

/** Task 5: a button drawn under the duel ([CocosReplayLayout.footer]): its words and the action it picks. */
@Serializable
data class CocosDuelButton(val text: String, val action: String)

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
    /** Task 6 (2v2): its partner's Guard Ally is up ("· GUARDED" is in [classStatus], drawn in gold). */
    val guarded: Boolean = false,
    /** Task 6 (2v2): knocked out, drawn dimmed. */
    val dimmed: Boolean = false,
    /** Task 7: the hero's slot (the effects' anchor): the tournament's wire slot; the Arena's opponent 1; -1 none. */
    val slot: Int = -1,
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

/**
 * Task 7: one raw effect input ([DuelFxInput]) as C++ reads it; `cpp/fx` maps it to the effects (`rrfx::Input`). The same
 * field names; [source] and [selfEffect] by their names, [element] lowercase ("" none), [label] the card's catalog name.
 * [cardKey]: the card's catalog id, where the scene finds the dragged card a bolt leaves from ("" none).
 */
@Serializable
data class CocosFxInput(
    val seq: Long,
    val source: String,
    val caster: Int,
    val target: Int,
    val aimed: Int = -1,
    val cardId: Int = 0,
    val cardKey: String = "",
    val label: String = "",
    val element: String = "",
    val amount: Int = 0,
    val weakness: Boolean = false,
    val blocked: Boolean = false,
    val knockedOut: Boolean = false,
    val poison: Boolean = false,
    val siphon: Boolean = false,
    val reflected: Int = 0,
    val selfEffect: String = DuelFxInput.SelfEffect.CAST.name,
    val healed: Int = 0,
    val power: Int = 0,
    val revived: Boolean = false,
    val shielded: Boolean = false,
    val guarded: Boolean = false,
) {
    companion object {
        fun of(i: DuelFxInput, balance: Balance) = CocosFxInput(
            i.seq, i.source.name, i.caster, i.target, i.aimed, i.cardId, balance.cardByWireId(i.cardId)?.id.orEmpty(), i.label,
            i.element, i.amount, i.weakness, i.blocked, i.knockedOut, i.poison, i.siphon, i.reflected, i.selfEffect.name,
            i.healed, i.power, i.revived, i.shielded, i.guarded,
        )
    }
}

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
    /** Task 6 (2v2): false for my partner, whose power isn't on the wire (no gauge on its card). */
    val showsPower: Boolean = true,
    /** Task 6 (2v2): knocked out, drawn dimmed. */
    val dimmed: Boolean = false,
    /** Task 7: the hero's slot (the effects' anchor): the tournament's wire slot; the Arena's me 0; -1 none. */
    val slot: Int = -1,
)

/**
 * Task 6 (2v2): a hero a dragged card may land on: its [slot], its card's place ([rect], the Kotlin layout's), its [name],
 * and the hand's [cards] that may be cast there (`DuelSource.canTarget`). A drop on a target whose [cards] lack the card
 * still reports the slot (the core then says "not now"); C++ only draws and reports.
 */
@Serializable
data class CocosDuelTarget(
    val slot: Int, val rect: CocosReplayRect, val name: String, val cards: List<String>,
    /** Task 7: what TalkBack reads for this hero's card (its name, class, HP and chips, the words drawn on it). */
    val label: String = "",
    /** Task 7 (Decision 7): TalkBack's custom actions, parallel to [cards]: "Cast {card} on {name}" (shared `TeamDuel.castOn`). */
    val actions: List<String> = emptyList(),
)

/**
 * Task 6 (2v2): a hero aiming a card at the hero in [slot]: the caster's [portrait] ringed in the card's element colour
 * ([ring]), [alpha] fainter early in the drag (stepped, so a moving aim rebuilds the scene only at a step). Hidden from
 * TalkBack (INCOMING! and the Message card say it). Swift twin: `DuelAimBadge`.
 */
@Serializable
data class CocosAimBadge(val slot: Int, val caster: Int, val portrait: String, val ring: String, val alpha: Float, val rect: CocosReplayRect)

/** Task 6 (2v2): a team's name ("Vex & Mara", shared `TeamName.of`) over its heroes. [align]: "center" or "left". */
@Serializable
data class CocosTeamCaption(val text: String, val rect: CocosReplayRect, val color: String, val size: Float, val align: String,
                            val shadow: Boolean)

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
    val settingsShortcut: Boolean = false,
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
    /**
     * Task 5 (Decision 3), the tournament duel; every default is the Arena's behaviour. [spectating]: a watched match,
     * read-only (no hand, no drag, no power gauge, the party card is side A's hero, not "(you)").
     */
    val spectating: Boolean = false,
    /** The tournament countdown's second line, "Starting in {n}" filled in (the Message card's [message] holds it too). */
    val countdownLine: String? = null,
    /** The tournament clock's whole seconds left (core `wholeSecondsLeft` of `DuelUi.liveEndsAtMs`); null: the Arena's clock. */
    val clockSeconds: Int? = null,
    /**
     * My gauge's exact power in thousandths (`DuelPower`); C++ refills it from here at [powerRefillPerSecond] between
     * revisions, which Kotlin publishes at whole points. Null: [local]'s.
     */
    val powerMilli: Int? = null,
    /** While [spectating]: the Message card's line (the newest neutral hit, "{name} wins!" or the replay line). */
    val watchLine: String? = null,
    /** While [spectating]: "Watching: {a} against {b}", drawn in the hand's place. */
    val watchRow: String? = null,
    /** While [spectating]: STOP WATCHING under the duel ([CocosReplayLayout.footer]). */
    val footer: CocosDuelButton? = null,
    /**
     * Task 6 (fold-in 1): points a second C++ refills my gauge from [powerMilli] between revisions (Kotlin publishes only
     * when a whole point changes); null: no local refill (the Arena, the countdown, watching).
     */
    val powerRefillPerSecond: Int? = null,
    /** Task 6 (2v2): every hero a dragged card may land on; empty: the Arena's one opponent ([CocosReplayLayout.opponent]). */
    val targets: List<CocosDuelTarget> = emptyList(),
    /** Task 6 (2v2): who aims a card at whom. */
    val aimBadges: List<CocosAimBadge> = emptyList(),
    /** Task 6 (2v2): the other team's name over its heroes, then mine over the party column. */
    val teamCaptions: List<CocosTeamCaption> = emptyList(),
    /** Task 7 (Decision 7): the Message card's first line when TalkBack announces it politely (the watched winner); else null. */
    val announce: String? = null,
    /**
     * Task 7 (perf): `System.nanoTime()` when the update this revision shows reached Kotlin (a match client's State applied
     * on the main thread; else the publish). Not drawn: C++'s render-latency log measures from here to the drawn frame.
     */
    val sourceNanos: Long = 0,
    /**
     * Task 7 (perf): [sourceNanos] is when a received update reached Kotlin (the tournament duel's match client applied a
     * host message); false: the revision's own publish (a clock second, the Arena). Picks C++'s latency trace counter.
     */
    val sourceFromUpdate: Boolean = false,
    /** Task 7: the effects' raw inputs by slot (the Arena client's or the match client core's), newest last. */
    val fxInputs: List<CocosFxInput> = emptyList(),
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
    /** Task 5: a host-run tournament duel ([CocosDuelSession]); the clock is [clockSeconds] (none while not [live]). */
    val tournament: Boolean = false,
    /** Task 5: the tournament duel is on (casts count); false in its countdown and once a watched match has ended. */
    val live: Boolean = true,
    val spectating: Boolean = false,
    val countdownLine: String? = null,
    val clockSeconds: Int? = null,
    val powerMilli: Int? = null,
    val watchLine: String? = null,
    val watchRow: String? = null,
    val footer: CocosDuelButton? = null,
    val powerRefillPerSecond: Int? = null,
    /**
     * Task 6: a 2v2 match (fighting or watching): the four heroes, the team names and the aims (each aim's progress stepped
     * by the adapter). Null: 1v1 and the Arena, drawn exactly as before.
     */
    val teams: DuelTeams? = null,
    /** Task 6 (2v2): by slot, the hand's card ids that may be cast on that hero; empty while nothing can be dragged. */
    val targetCards: Map<Int, List<String>> = emptyMap(),
    /** Task 6 (2v2): the opponent whose aim at me shows INCOMING! (with [incomingCard]). */
    val incomingSlot: Int? = null,
    /**
     * Task 7 (Decision 7): the Message card's line TalkBack announces politely (a polite live region): the watched winner
     * line only (`DuelUi.watchWinner`); null for every other line.
     */
    val announce: String? = null,
    /** Task 7: the effects' raw inputs ([DuelFxInput], newest last). */
    val fxInputs: List<DuelFxInput> = emptyList(),
    /** Task 7: the slots of [local] and [opponent] (1v1): the Arena's 0 and 1; a tournament match's wire slots. */
    val localSlot: Int = 0,
    val opponentSlot: Int = 1,
)

internal fun ArenaOpponent.asHeroView() = ArenaHeroView(
    hp = hp, maxHp = maxOf(1, maxHp), powerMilli = 0, hand = emptyList(),
    weakness = glow ?: Element.PHYSICAL, glowing = glow != null, shielded = shielded, knockedOut = knockedOut, effects = effects,
)

internal object CocosReplaySnapshotFactory {
    private const val MESSAGE_AMBER = "E0A13B"
    private const val GOLD = "FFD75E"
    private const val WARN = "FF7A45"
    private const val TEXT = "F2EAD8"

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
        val countdownLine = state.countdownLine.takeIf { state.phase == CocosReplayPhase.COUNTDOWN }
        // Task 5: a tournament countdown is "Lava Bridge" / "Starting in 3"; watching shows the newest neutral hit line,
        // the winner or the replay line (the stage's name before the first hit), never how to cast. Swift `ArenaDuelView`.
        val watching = state.spectating && state.phase != CocosReplayPhase.COUNTDOWN
        val message = if (countdownLine != null) listOf(stage.name, countdownLine)
        else if (watching) listOf(state.watchLine ?: stage.name)
        else CocosArenaMessage.lines(
            phase = messagePhase,
            stage = stage,
            countdownS = state.countdownSeconds,
            // 2v2: "Drag a card onto Tess & Gorin" (Compose: the other team's name).
            opponentName = state.teams?.opponentTeam ?: state.opponentSide.name,
            lastLine = newest?.text,
            matchId = state.matchId,
            detail = detail,
            selected = selected,
        )
        val incoming = state.incomingCard?.let(balance::card)
        val power = state.local.powerMilli / 1000.0
        // Task 6: a 2v2 match draws its four heroes from [CocosReplayState.teams]: the other team side by side at the top,
        // the party column partner then me (watching: side B on top, side A below, in slot order).
        val teams = state.teams?.takeIf { it.opponents.isNotEmpty() && it.party.isNotEmpty() }
        val opponentCount = teams?.opponents?.size ?: (state.otherOpponents.size + 1)
        val partySize = teams?.party?.size ?: (state.teammates.size + 1)
        val shell = layout(viewport, state.phase, partySize, opponentCount, footer = state.footer != null)

        fun opponent(side: CocosArenaSideConfig, hero: ArenaHeroView, incoming: CardDef?, warning: Boolean = false,
                     guarded: Boolean = false): CocosReplayOpponent {
            val className = classOf(balance, side.classId)?.name.orEmpty()
            return CocosReplayOpponent(
                name = side.name,
                classTitle = className,
                classStatus = className + (if (hero.effects.isEmpty()) "" else " · " + hero.effects) + (if (hero.shielded) " · SHIELDED" else "") +
                    (if (guarded) " · ${TeamDuel.text.guarded}" else ""),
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
                guarded = guarded,
                dimmed = teams != null && hero.knockedOut,
            )
        }
        fun partyMember(side: CocosArenaSideConfig, hero: ArenaHeroView, mine: Boolean, duelHero: DuelHero? = null): CocosReplayLocal {
            val localClass = classOf(balance, side.classId)
            // Task 5: my gauge refills locally between the host's States ([CocosReplayState.powerMilli]).
            val power = (if (mine) state.powerMilli ?: hero.powerMilli else hero.powerMilli) / 1000.0
            return CocosReplayLocal(
                name = side.name,
                // A watched hero (side A) is not this phone's: no "(you)".
                displayName = if (mine && !state.spectating) "${side.name} (you)" else side.name,
                classTitle = localClass?.name.orEmpty(),
                portrait = CocosArenaAssets.portrait(side.portraitId),
                portraitColor = CocosArenaAssets.portraitColor(side.portraitId),
                hp = hero.hp,
                maxHp = hero.maxHp,
                hpText = "${NumberText.grouped(hero.hp)} / ${NumberText.grouped(hero.maxHp)} HP",
                power = power,
                maxPower = balance.power.max,
                powerName = localClass?.powerName.orEmpty(),
                powerLabel = localClass?.powerName.orEmpty().uppercase(),
                powerText = "${power.toInt()} / ${balance.power.max}",
                powerColor = CocosArenaAssets.powerColor(side.classId),
                // 2v2 (Compose `ArenaPartyMember.chips`): KNOCKED OUT first, GUARDED last.
                chips = if (duelHero == null) chips(hero) else listOfNotNull(
                    if (duelHero.knockedOut) CocosReplayChip(TeamDuel.text.knockedOut, WARN) else null,
                ) + chips(hero) + listOfNotNull(if (duelHero.guarded) CocosReplayChip(TeamDuel.text.guarded, GOLD) else null),
                shielded = hero.shielded,
                knockedOut = hero.knockedOut,
                // My partner's power isn't on the wire: no gauge on its card.
                showsPower = duelHero?.hasPower ?: true,
                dimmed = duelHero?.knockedOut == true,
            )
        }
        // 2v2: the four heroes' cards and their places, by slot (targets, aim badges).
        val opponentCards = mutableMapOf<Int, CocosReplayOpponentGeometry>()
        val partyCards = mutableMapOf<Int, CocosReplayPartyGeometry>()
        val primary = teams?.opponents?.first()
        val meHero = teams?.party?.last()
        val localSide = meHero?.side() ?: state.localSide
        // 2v2: my hero's HP and statuses from its seat (watching: side A's last hero); the hand and power stay mine.
        val localView = meHero?.view(state.local.powerMilli, state.local.hand) ?: state.local
        var memberBottom = shell.partyMember.member.y - 6
        val teammates = if (teams != null) {
            meHero?.let { partyCards[it.slot] = shell.partyMember }
            teams.party.dropLast(1).takeLast(shell.visiblePartySize - 1).asReversed().map { h ->
                val geometry = partyGeometry(shell.party, shell.large, viewport.fontScale, shell.visiblePartySize, false, memberBottom)
                memberBottom = geometry.member.y - 6
                partyCards[h.slot] = geometry
                CocosTeammate(partyMember(h.side(), h.view(), false, h).copy(slot = h.slot), geometry)
            }.asReversed()
        } else state.teammates.takeLast(shell.visiblePartySize - 1).asReversed().map { mate ->
            val geometry = partyGeometry(shell.party, shell.large, viewport.fontScale, shell.visiblePartySize, false, memberBottom)
            memberBottom = geometry.member.y - 6
            val side = CocosArenaSideConfig(mate.name, mate.classId, mate.portraitId)
            val hero = ArenaHeroView(mate.hp, mate.maxHp, mate.powerMilli, emptyList(), Element.PHYSICAL, false, false)
            CocosTeammate(partyMember(side, hero, false), geometry)
        }.asReversed()
        val otherOpponents = if (teams != null) {
            primary?.let { opponentCards[it.slot] = shell.opponent }
            teams.opponents.drop(1).mapIndexed { index, h ->
                val geometry = opponentGeometry(shell.backdrop, shell.large && shell.backdrop.h >= 240, viewport.fontScale,
                    opponentCount, index + 1)
                opponentCards[h.slot] = geometry
                val warning = state.incomingVisible && state.incomingSlot == h.slot
                CocosExtraOpponent(opponent(h.side(), h.view(), incoming.takeIf { warning }, warning, h.guarded).copy(slot = h.slot), geometry)
            }
        } else state.otherOpponents.mapIndexed { index, extra ->
            val side = CocosArenaSideConfig(extra.name, extra.classId, extra.portraitId)
            CocosExtraOpponent(opponent(side, extra.asHeroView(), null),
                opponentGeometry(shell.backdrop, shell.large && shell.backdrop.h >= 240, viewport.fontScale,
                    opponentCount, index + 1))
        }
        val primaryWarning = state.incomingVisible && (primary == null || state.incomingSlot == primary.slot)
        val opponentCard = if (primary != null) {
            opponent(primary.side(), primary.view(), incoming.takeIf { primaryWarning }, primaryWarning, primary.guarded)
        } else {
            opponent(state.opponentSide, state.opponent, incoming, state.incomingVisible)
        }.copy(slot = primary?.slot ?: state.opponentSlot)
        val localCard = partyMember(localSide, localView, true, meHero).copy(slot = meHero?.slot ?: state.localSlot)
        // Task 7: what TalkBack reads for each 2v2 hero's card (the words drawn on it), by slot.
        val spoken = buildMap {
            primary?.let { put(it.slot, opponentCard.spoken()) }
            teams?.opponents?.drop(1)?.zip(otherOpponents)?.forEach { (h, o) -> put(h.slot, o.person.spoken()) }
            teams?.party?.dropLast(1)?.takeLast(teammates.size)?.zip(teammates)?.forEach { (h, m) -> put(h.slot, m.person.spoken()) }
            meHero?.let { put(it.slot, localCard.spoken()) }
        }
        val targets = if (teams == null || state.targetCards.isEmpty()) emptyList() else
            (teams.opponents.mapNotNull { h -> opponentCards[h.slot]?.let { h to it.hit } } +
                teams.party.mapNotNull { h -> partyCards[h.slot]?.let { h to it.member } }).map { (h, rect) ->
                val cards = state.targetCards[h.slot].orEmpty()
                CocosDuelTarget(h.slot, rect, h.name, cards, spoken[h.slot] ?: h.name,
                    cards.map { id -> TeamDuel.castOn(balance.cards.firstOrNull { it.id == id }?.name ?: id, h.name) })
            }
        val aimBadges = if (teams == null) emptyList() else {
            // Where each hero's badges sit: inside its card's top-right corner (Compose `DuelAimBadges`, padding 6 dp).
            val cardOf = teams.all.associate { h ->
                h.slot to (opponentCards[h.slot]?.card?.let { it to 4 } ?: partyCards[h.slot]?.member?.let { it to 6 })
            }
            teams.aims.groupBy { it.target }.flatMap { (target, aims) ->
                val (card, top) = cardOf[target] ?: return@flatMap emptyList()
                aims.mapIndexedNotNull { i, aim ->
                    val caster = teams.hero(aim.caster) ?: return@mapIndexedNotNull null
                    val x = card.right - 6 - aims.size * BADGE_DP - (aims.size - 1) * 3 + i * (BADGE_DP + 3)
                    CocosAimBadge(target, aim.caster, CocosArenaAssets.portrait(caster.portraitId),
                        balance.cardByWireId(aim.card)?.element?.let(CocosArenaAssets::elementColor) ?: GOLD,
                        ((0.45f + 0.55f * aim.progress.coerceIn(0f, 1f)) * 100).roundToInt() / 100f,
                        CocosReplayRect(x, card.y + top, BADGE_DP, BADGE_DP))
                }
            }.sortedBy { b -> teams.aims.indexOfFirst { it.caster == b.caster && it.target == b.slot } }
        }
        val teamCaptions = if (teams == null) emptyList() else listOfNotNull(
            // The other team's name over its cards (12 sp bold, on the art); mine at the party column's top left in gold.
            // Task 7 fold-in 5: only between the stage-title row (title and clock) and the cards' hit area (INCOMING!);
            // a backdrop too short for that row leaves it out (the hint, the watch row and each card still name them).
            ((12 * viewport.fontScale * 1.2f).roundToInt()).let { h ->
                val top = opponentCards.values.minOfOrNull { it.hit.y } ?: shell.backdrop.bottom
                val titleBottom = maxOf(shell.stageTitle.bottom, shell.stageClock.bottom)
                val y = top - 2 - h
                if (y < titleBottom) null
                else CocosTeamCaption(teams.opponentTeam, CocosReplayRect(shell.backdrop.x + 8, y,
                    (shell.backdrop.w - 16).coerceAtLeast(0), h), TEXT, 12f, "center", shadow = true)
            },
            CocosTeamCaption(teams.partyTeam, CocosReplayRect(shell.party.x + 10, shell.party.y + 4, (shell.party.w - 20).coerceAtLeast(0),
                (11 * viewport.fontScale * 1.2f).roundToInt()), GOLD, 11f, "left", shadow = false),
        )
        val hand = if (state.phase != CocosReplayPhase.LIVE || state.spectating) emptyList() else {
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
                        summary = CardText.duelSummary(card, balance.heal, solo = teams == null),
                        tag = if (teams == null && !card.isAttack) "SELF" else CocosArenaAssets.tag(card),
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
            clock = if (state.tournament) state.clockSeconds?.let { "%d:%02d".format(it / 60, it % 60) }.orEmpty()
                else clock(state, balance),
            stageName = stage.name,
            stageTitle = stage.name.uppercase(),
            stageAsset = stage.asset,
            header = state.header,
            buttonText = buttonText,
            interactive = state.interactive && state.phase == CocosReplayPhase.LIVE && !state.spectating,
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
                // Watching: the hit line in the text colour while live, the winner (or replay) line in gold.
                CocosReplayPhase.LIVE -> if (watching) (if (state.live) TEXT else GOLD) else when {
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
            opponent = opponentCard,
            local = localCard,
            otherOpponents = otherOpponents,
            teammates = teammates,
            hand = hand,
            reducedEffects = reducedEffects,
            events = state.events,
            spectating = state.spectating,
            countdownLine = countdownLine,
            clockSeconds = state.clockSeconds,
            powerMilli = state.powerMilli,
            watchLine = state.watchLine,
            watchRow = state.watchRow,
            footer = state.footer,
            powerRefillPerSecond = state.powerRefillPerSecond,
            targets = targets,
            aimBadges = aimBadges,
            teamCaptions = teamCaptions,
            announce = state.announce?.takeIf { it == message.firstOrNull() },
            fxInputs = state.fxInputs.map { CocosFxInput.of(it, balance) },
        )
    }

    /** Task 7: an opponent's card as TalkBack reads it, the words drawn on it in order. */
    private fun CocosReplayOpponent.spoken() = listOfNotNull(name, classStatus.ifEmpty { null }, hpText, weaknessStatus,
        incomingText?.takeIf { incomingVisible }).joinToString(", ")

    /** Task 7: a party card as TalkBack reads it (the gauge's words only where it is drawn). */
    private fun CocosReplayLocal.spoken() = (listOfNotNull(displayName, classTitle.ifEmpty { null }, hpText) +
        chips.map { it.text } + listOfNotNull(if (showsPower) "$powerLabel $powerText" else null)).joinToString(", ")

    /** Task 6: an aim badge's size (Compose `DuelAimBadges`: 18 dp, 3 dp apart). */
    private const val BADGE_DP = 18

    /** A class by id; null for one this build doesn't know (a seat before it arrives), drawn with no class words. */
    private fun classOf(balance: Balance, id: String) = balance.classes.firstOrNull { it.id == id }

    private fun DuelHero.side() = CocosArenaSideConfig(name, classId, portraitId)

    private fun DuelHero.view(powerMilli: Int = 0, hand: List<Int> = emptyList()) =
        ArenaHeroView(hp, maxHp, powerMilli, hand, weakness, glowing, knockedOut, shielded, reflecting, poisoned, marked, effects = effects)

    internal fun newest(hit: CocosReplayFeedback?, result: CocosReplayFeedback?): CocosReplayFeedback? = when {
        hit == null -> result
        result == null -> hit
        result.seq > hit.seq -> result
        else -> hit
    }

    private fun chips(view: ArenaHeroView): List<CocosReplayChip> = listOfNotNull(
        if (view.effects.isNotEmpty()) CocosReplayChip(view.effects, GOLD) else null,
        if (view.glowing) CocosReplayChip("WEAK: ${view.weakness.name}", CocosArenaAssets.elementColor(view.weakness)) else null,
        if (view.shielded) CocosReplayChip("SHIELD UP", GOLD) else null,
        if (view.reflecting) CocosReplayChip("TAUNT: reflecting", GOLD) else null,
        if (view.poisoned) CocosReplayChip("POISONED", WARN) else null,
        if (view.marked) CocosReplayChip("MARKED", WARN) else null,
    )

    private fun clock(state: CocosReplayState, balance: Balance): String {
        if (state.phase == CocosReplayPhase.COUNTDOWN) return "0:00"
        val left = maxOf(
            0,
            ceil((balance.arena.matchMs - state.elapsedMs) / 1000.0).toInt(),
        )
        return "%d:%02d".format(left / 60, left % 60)
    }

    /** Task 5: STOP WATCHING's height under a watched duel (TournamentPage.cpp's action button: max(60, 38 + 22 × font)). */
    internal fun footerHeight(rawFontScale: Float): Int = maxOf(60, (38 + 22 * rawFontScale).roundToInt())

    private fun layout(viewport: CocosReplayViewport, phase: CocosReplayPhase, partySize: Int, opponentCount: Int,
                       footer: Boolean = false): CocosReplayLayout {
        val vertical = if (viewport.short) 8 else 16
        // The production shell's title row is the GameBrand: 36 dp tall, then a 10 dp gap before the duel column.
        val titleHeight = 36
        val titleGap = 10
        val duelX = 16
        val duelY = vertical + titleHeight + titleGap
        val duelWidth = (viewport.widthDp - 32).coerceAtLeast(0)
        // Task 5: a watched duel keeps STOP WATCHING under it (Swift VStack(spacing: 8) { duel; stop }).
        val footerReserve = if (footer) footerHeight(viewport.rawFontScale) + 8 else 0
        val duelHeight = (viewport.heightDp - 2 * vertical - titleHeight - titleGap - footerReserve).coerceAtLeast(0)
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
            footer = if (!footer) null else CocosReplayRect(duelX, duelY + duelHeight + 8, duelWidth,
                footerHeight(viewport.rawFontScale)),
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
