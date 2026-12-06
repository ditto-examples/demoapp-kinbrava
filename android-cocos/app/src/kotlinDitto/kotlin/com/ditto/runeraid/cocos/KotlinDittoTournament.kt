package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.DuelSource
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.TournamentClient
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyMatchView
import kotlinx.coroutines.flow.StateFlow

/** The kotlinDitto flavor's [CocosTournament]: the android/net [TournamentClient] and its match client, passed through. */
internal class KotlinDittoTournament(private val client: TournamentClient) : CocosTournament {
    override val state: StateFlow<TournamentUiState> get() = client.state
    override val match: StateFlow<TourneyMatchView> get() = client.matchClient.view
    override val duel: DuelSource get() = client.matchClient
    override var autoWatch: Boolean
        get() = client.autoWatch
        set(value) { client.autoWatch = value }
    override var autoPlay: Boolean
        get() = client.matchClient.autoPlay
        set(value) { client.matchClient.autoPlay = value }
    override var onCallAlert: (() -> Unit)?
        get() = client.onCallAlert
        set(value) { client.onCallAlert = value }

    override fun setScreenActive(active: Boolean) = client.setScreenActive(active)
    override fun setAppVisible(visible: Boolean) = client.setAppVisible(visible)
    override fun select(tournamentId: String) = client.select(tournamentId)
    override fun register(hero: HeroCharacter) = client.register(hero)
    override fun createTeam(hero: HeroCharacter, onWritten: () -> Unit) = client.createTeam(hero, onWritten)
    override fun joinTeam(code: String, hero: HeroCharacter, onWritten: () -> Unit) = client.joinTeam(code, hero, onWritten)
    override fun playSolo(hero: HeroCharacter, onWritten: () -> Unit) = client.playSolo(hero, onWritten)
    override fun leaveTeam(onWritten: () -> Unit) = client.leaveTeam(onWritten)
    override fun withdraw() = client.withdraw()
    override fun watch() = client.watch()
    override fun stopWatching() = client.stopWatching()
    override fun stopWatchingMatch() {
        if (client.matchClient.watching) client.matchClient.stop()
    }
    override fun heroChanged(hero: HeroCharacter?) = client.heroChanged(hero)
    override fun clearPlayer(newPlayerId: String) = client.clearPlayer(newPlayerId)
    override fun applyLaunchSwitch(value: String?, hero: HeroCharacter?) = client.applyLaunchSwitch(value, hero)
}
