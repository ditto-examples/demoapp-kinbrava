package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.DuelSource
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A [CocosTournament] with no Ditto: every call is recorded into [calls] (pass a shared list to read one order across
 * several fakes), and [onWritten] callbacks run at once, as the client does after a write was handed to Ditto.
 */
internal class FakeTournament(
    val calls: MutableList<String> = mutableListOf(),
    private val duelSource: DuelSource? = null,
) : CocosTournament {
    val mutableState = MutableStateFlow(TournamentUiState())
    override val state: StateFlow<TournamentUiState> = mutableState
    val mutableMatch = MutableStateFlow(TourneyMatchView())
    override val match: StateFlow<TourneyMatchView> = mutableMatch
    override val duel: DuelSource get() = duelSource ?: error("not used here")
    override var autoWatch = false
    override var autoPlay = false
    override var onCallAlert: (() -> Unit)? = null
    override fun setScreenActive(active: Boolean) { calls += "screen:$active" }
    override fun setAppVisible(visible: Boolean) { calls += "visible:$visible" }
    override fun select(tournamentId: String) { calls += "select:$tournamentId" }
    override fun register(hero: HeroCharacter) { calls += "register:${hero.name}" }
    override fun createTeam(hero: HeroCharacter, onWritten: () -> Unit) { calls += "create"; onWritten() }
    override fun joinTeam(code: String, hero: HeroCharacter, onWritten: () -> Unit) { calls += "join:$code"; onWritten() }
    override fun playSolo(hero: HeroCharacter, onWritten: () -> Unit) { calls += "solo"; onWritten() }
    override fun leaveTeam(onWritten: () -> Unit) { calls += "leave"; onWritten() }
    override fun withdraw() { calls += "withdraw" }
    override fun watch() { calls += "watch" }
    override fun stopWatching() { calls += "stopWatching" }
    override fun stopWatchingMatch() { calls += "stopWatchingMatch" }
    override fun heroChanged(hero: HeroCharacter?) { calls += "hero:${hero?.name}" }
    override fun clearPlayer(newPlayerId: String) { calls += "clearPlayer:$newPlayerId" }
    override fun applyLaunchSwitch(value: String?, hero: HeroCharacter?) { calls += "launch:$value:${hero?.name}" }
}
