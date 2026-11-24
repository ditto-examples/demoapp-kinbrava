package com.ditto.runeraid.net

import com.ditto.runeraid.rules.ArenaHero
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Element
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The look-only 2v2 duel behind `--es arenaMock 2v2` (user, 2026-11-22: "i need to see 2 vs 2 on fold"). Real matches
 * are 1v1 (Stage 1); this fills [ArenaClient.UiState] with two opponents (Vex, Mara), a teammate (Gorin) and you, so the
 * real duel screen can be seen with N opponents and N party members. Names are hero names, never slots.
 */
object ArenaMock {
    /** The mock's seed: [ArenaStage.pick] gives lava_bridge unless `--es arenaStage` says otherwise. */
    val SEED: Int = ArenaStage.ALL.indexOfFirst { it.id == "lava_bridge" }.let { if (it < 0) 0 else it }

    /** [classId]: your hero's class; your hand is dealt from its real Arena deck ([ArenaHero]), as in a match. */
    fun state2v2(nowMs: Long, classId: String = "cleric", balance: Balance = Balance.default): ArenaClient.UiState {
        val cls = balance.classes.firstOrNull { it.id == classId }?.id ?: balance.classes.first().id
        val hero = ArenaHero(balance, cls, nowMs).view(nowMs)
        val smite = balance.cards.firstOrNull { it.name == "Smite" }?.name ?: "Smite"
        // Each member's max HP is its class's PvP HP (balance `arenaHp`), with HP kept at the same share of it.
        fun hp(classId: String) = balance.classes.firstOrNull { it.id == classId }?.arenaHp ?: 300
        val vex = hp("mage"); val mara = hp("warrior"); val gorin = hp("cleric")
        return ArenaClient.UiState(
            phase = ArenaClient.Phase.Live,
            seed = SEED,
            liveSinceMs = nowMs,
            opponent = ArenaClient.Opponent("mock-vex", "", "Vex", "mage", 3, hp = vex * 196 / 300, maxHp = vex, glow = Element.POISON),
            otherOpponents = listOf(ArenaClient.Opponent("mock-mara", "", "Mara", "warrior", 6, hp = mara * 288 / 360, maxHp = mara, shielded = true)),
            teammates = listOf(ArenaClient.Teammate("Gorin", "cleric", 9, gorin * 231 / 300, gorin, 6_200)),
            me = hero.copy(hp = hero.maxHp * 7 / 8, powerMilli = 4_400),
            lastResult = TableClient.CastFeedback(0, "Gorin hit Vex with $smite: 12", true, false, seq = 1),
        )
    }

    /** One 100 ms step: power regenerates and wraps (so the gauge keeps filling), HP drifts a little. */
    fun tick(s: ArenaClient.UiState, step: Int): ArenaClient.UiState {
        val max = Balance.default.power.max * 1000
        val me = s.me?.let { it.copy(powerMilli = (it.powerMilli + 60) % (max + 1)) }
        val team = s.teammates.map { it.copy(powerMilli = (it.powerMilli + 45) % (max + 1)) }
        val opp = if (step % 30 == 0) s.opponent?.let { it.copy(hp = if (it.hp > 60) it.hp - 12 else it.maxHp) } else s.opponent
        return s.copy(me = me, teammates = team, opponent = opp)
    }
}

/**
 * The mock's 100 ms ticker ([ArenaMock.tick] on [state]), owned by [ArenaClient]: [ArenaClient.startMock] starts it and
 * [ArenaClient.leave] stops it, so a real match later in the same process never gets mock ticks. A tick only touches the
 * state while the mock runs (checked inside the update, so a tick racing [stop] does nothing). [now] is the clock the match
 * clock reads; [matchMs] its length (the mock restarts it 5 s before it would end).
 */
class ArenaMockRunner(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val state: kotlinx.coroutines.flow.MutableStateFlow<ArenaClient.UiState>,
    private val now: () -> Long,
    private val matchMs: () -> Long,
) {
    /** True from [start] until [stop]. */
    @Volatile var running = false
        private set
    private var job: kotlinx.coroutines.Job? = null

    /** Puts [initial] on screen and ticks every 100 ms until [stop]. A second start replaces the first ticker. */
    @Synchronized
    fun start(initial: ArenaClient.UiState) {
        job?.cancel()
        running = true
        state.value = initial
        job = scope.launch {
            var t = 0
            while (running) {
                delay(100); t++
                tickOnce(t)
            }
        }
    }

    /** One tick: a no-op once [stop] ran. */
    internal fun tickOnce(step: Int) {
        state.update { st ->
            if (!running) return@update st
            // The match clock starts over before it runs out (the mock never ends).
            val restart = (st.liveSinceMs ?: 0) + matchMs() - 5_000 < now()
            ArenaMock.tick(if (restart) st.copy(liveSinceMs = now()) else st, step)
        }
    }

    /** Stops the ticker (idempotent). */
    @Synchronized
    fun stop() {
        running = false
        job?.cancel(); job = null
    }
}
