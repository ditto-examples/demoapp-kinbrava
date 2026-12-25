package com.ditto.runeraid.cocos

import android.content.SharedPreferences
import android.os.SystemClock
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.net.EventSettings
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.ArenaMessage
import com.ditto.runeraid.net.ArenaMessagePhase
import com.ditto.runeraid.net.ArenaStage
import com.ditto.runeraid.net.ArenaOffline
import com.ditto.runeraid.net.ArenaPhase
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.SoundText
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.PlayerMetadata
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.rules.tutorialPage
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.net.StreamTopic
import com.ditto.runeraid.net.describeLinks
import com.ditto.runeraid.net.TransportSet
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TablePhase
import com.ditto.runeraid.rules.PlayerNames
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.LocalClaims
import com.ditto.runeraid.stats.PlayerRank
import com.ditto.runeraid.stats.RunLabel
import com.ditto.runeraid.rules.NumberText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.json.JSONArray
import org.json.JSONObject

/** Routes and commands run on the main thread. Cocos draws immutable snapshots on its GL thread. */
internal class PlayerNavigation(
    private val table: TableClient,
    private val arena: ArenaClient,
    private val service: DittoService,
    private val roster: CharacterRoster,
    private val prefs: SharedPreferences,
    private val startMatch: (() -> Unit) -> Unit,
    /** The PvP Tournament (kotlinDitto), with its page gate; null in the cppDitto flavor (no TOURNAMENT button). */
    private val tournament: CocosTournament? = null,
    private val tournamentGate: TournamentPageGate? = null,
    /** The Bluetooth / nearby permissions not granted yet (the tournament lobby's permissions line). */
    private val missingPermissions: () -> List<String> = { emptyList() },
) {
    private val raidActions = CocosRaidActions(table)
    /** The tournament lobby's taps and TEAM CODE field (null without the tournament, cppDitto). */
    private val tourneyLobby = tournament?.let { CocosTournamentLobby(it) { if (page == TOURNAMENT_PAGE) publish() } }
    /**
     * Task 5: my countdown and live duel, and a watched duel, drawn by the Arena's renderer over the TOURNAMENT page. The
     * party card shows the selected hero's portrait and class (Swift `table.portraitID` / `classID`).
     */
    private val tourneyDuel = tournament?.let { t ->
        CocosTournamentDuel(t, look = { CocosDuelLook(table.state.value.classId, table.state.value.portraitId) })
    }
    private var scope: CoroutineScope? = null
    private var page = "MENU"
    private var tutorial: JSONObject? = null
    private var duelTickAt = 0L
    /** [page] as a flow, for the presence place (the Tournament lobby reports `lobby`). */
    private val pageFlow = MutableStateFlow(page)
    private var overlayReturn = "MENU"
    private val titleTaps = ArrayDeque<Long>()
    private var settingsOverMatch = false
    private val codesHero = MutableStateFlow<String?>(null)
    private var history: List<LocalClaim>? = null
    private var expandedHash: String? = null
    private var boardReturn = "MENU"
    private var allTime = false
    private val observeMesh = MutableStateFlow(false)
    private var mesh: CocosMeshScreen? = null
    private var visible = true
    fun setVisible(value: Boolean) {
        if (value && !visible) duelTickAt = SystemClock.elapsedRealtime()
        visible = value
        observeMesh.value = visible && page == "PRESENCE"
        // In the background the booth ping's idle link closes (final review I1).
        TournamentWiring.visibility(value, tournament)
        // Back from the permission dialog: the lobby's permissions line follows the grants.
        if (value) TournamentWiring.resumed(page, open = scope != null, publish = ::publish)
    }

    private var presenceReturn = "MENU"
    private var openedRadios = TransportSet.ALL
    private var radios = TransportSet.ALL
    private var radioHint = ""
    private var openedEvent = EventSettings()
    private var eventDraft = EventSettings()
    private var botPanel = false
    private var botSkill = BotSkill.GOOD
    private var botClass = "mage"
    private var nearest = true
    private var botCode = ""
    private var lobby = "RAID"
    private var draft = HeroCharacter(name = "", classId = "warrior", portraitId = 1)
    private var triedSave = false
    private var subscription: Job? = null
    @Volatile var settingsBackdrop = ""
        private set
    private var last = ""

    fun open(scope: CoroutineScope, extras: LaunchExtras) {
        subscription?.cancel()
        this.scope = scope
        page = TournamentWiring.startPage(extras, tableIdle = table.state.value.phase == TablePhase.Idle,
            hasTournament = tournament != null, matchActive = tournament?.match?.value?.let(TournamentWiring::matchActive) == true)
        if (page == TOURNAMENT_PAGE) lobby = page
        readSettings()
        if (extras.autoAim) table.autoAim = true
        // After `--es hero` (the launcher announced it before navigation opened), so the switch registers that hero.
        tournament?.let { TournamentWiring.applyLaunch(extras, it, roster.state.value.selected) }
        // With `--es tourney` the tournament match auto-casts instead (applyLaunch); never Raid bot mode.
        if (TournamentWiring.startsRaidBot(extras)) {
            startBot(BotSkill.GOOD, extras.classId ?: table.state.value.classId, extras.joinCode, remember = false)
            if (page == "MENU") page = "RAID"
        }
        if (extras.joinCode != null && extras.arena == null && table.state.value.phase == TablePhase.Idle) {
            table.setCode(extras.joinCode)
            if (table.state.value.code.length == 4) table.join()
        }
        subscription = scope.launch(Dispatchers.Main.immediate) {
            launch {
                combine(table.state, arena.state, pageFlow) { raid, match, shown ->
                    val place = when {
                        match.phase != ArenaPhase.Lobby -> PlayerMetadata.Place.ARENA
                        // The Tournament lobby reports `lobby` (no new presence value older builds wouldn't know).
                        shown == TOURNAMENT_PAGE -> PlayerMetadata.Place.LOBBY
                        raid.phase is TablePhase.Connected && (raid.roomIndex != null || raid.raid?.monsters?.isNotEmpty() == true) -> PlayerMetadata.Place.RAID
                        raid.phase is TablePhase.Connected -> PlayerMetadata.Place.LOBBY
                        else -> PlayerMetadata.Place.MENU
                    }
                    place to (place == PlayerMetadata.Place.RAID && raid.results == null)
                }.distinctUntilChanged().collect { (place, inRoom) ->
                    service.setPlace(place)
                    CocosReplayBridge.setInRoom(inRoom)
                }
            }
            launch {
                combine(table.state, arena.state, pageFlow) { raid, match, shown ->
                    raid.botActive || raid.phase is TablePhase.Connected || match.phase != ArenaPhase.Lobby ||
                        shown == TOURNAMENT_PAGE
                }.distinctUntilChanged().collect { CocosReplayBridge.setKeepScreenOn(it) }
            }
            launch {
                observeMesh.collectLatest { active ->
                    if (active) service.meshSnapshots().collect { snapshot ->
                        if (page == "PRESENCE") {
                            mesh?.receive(snapshot)
                            publish()
                        }
                    }
                }
            }
            launch { roster.state.collect { publish() } }
            launch {
                codesHero.collectLatest { hero ->
                    if (hero != null) watchPrizeHistory(prefs).collectLatest entries@{ entries ->
                        if (codesHero.value != hero) return@entries
                        history = LocalClaims.forHero(entries, hero)
                        publish()
                        for (claim in history.orEmpty().asReversed()) {
                            if (ClaimHashes.get(claim.code) == null && ClaimHashes.hash(claim.code) != null &&
                                codesHero.value == hero) publish()
                        }
                    }
                }
            }
            launch {
                var seated = table.state.value.phase is TablePhase.Connected
                table.state.collect {
                    // Game sound: this phone just got its seat at a table (Welcome).
                    val nowSeated = it.phase is TablePhase.Connected
                    if (nowSeated && !seated) CocosSound.cue("ui.join")
                    seated = nowSeated
                    raidActions.sync(it)
                    if (page == "MENU" && it.phase != TablePhase.Idle) {
                        page = "RAID"
                        lobby = page
                    }
                    if (page == "RAID") publish()
                }
            }
            launch {
                table.state.map { if (it.phase == TablePhase.Idle) null else table.hub }
                    .distinctUntilChanged().collectLatest { hub ->
                        hub?.state?.map { it.peers.find { peer -> peer.peerKey == table.state.value.hostPeerKey } }
                            ?.distinctUntilChanged()?.collect { if (page == "RAID" || page == "SETTINGS") publish() }
                    }
            }
            launch {
                table.state.map { it.pendingCatch }.distinctUntilChanged().collectLatest { pending ->
                    if (pending != null) {
                        delay((pending.receivedAtMs + pending.windowMs - SystemClock.elapsedRealtime()).coerceAtLeast(0))
                        if (table.state.value.pendingCatch == pending) table.answerCatch(false, 0f)
                    }
                }
            }
            launch {
                table.state.map { it.roomResults?.takeUnless { b -> b.lastRoom }?.roomIndex }
                    .distinctUntilChanged().collectLatest { room ->
                        while (room != null && table.state.value.roomResults?.secondsLeft(SystemClock.elapsedRealtime()) != 0) {
                            delay(250)
                            if (page == "RAID") publish()
                        }
                    }
            }
            launch {
                table.state.map { it.runClaim?.code }.distinctUntilChanged().collectLatest { code ->
                    if (code != null) {
                        ClaimHashes.hash(code)
                        if (page == "RAID") publish()
                    }
                }
            }
            launch { arena.state.collect { if (page == "ARENA" && it.phase == ArenaPhase.Lobby) publish() } }
            tournament?.let { t ->
                // The watch card's "Watching: {a} against {b}" is the duel's row.
                launch {
                    combine(t.state, t.match, t.duel.duel.map { it.watchRow }.distinctUntilChanged()) { _, _, _ -> }
                        // Also under System Configuration opened over the duel, so the duel ends with the match.
                        .collect { if (page == TOURNAMENT_PAGE || (page == "SETTINGS" && settingsOverMatch)) publish() }
                }
            }
            launch { table.settings.effective.collect { if (page == "MENU" || page == "SETTINGS" || page == "LEADERBOARDS") publish() } }
            launch { service.status.collectLatest { status ->
                if (page == "SETTINGS" && status.started && radios == openedRadios) {
                    openedRadios = status.transportSet
                    radios = openedRadios
                }
                publish()
                service.stats?.data?.collect { if (page == "LEADERBOARDS" || page == "CODES" || (page == "RAID" && table.state.value.runClaim != null)) publish() }
            } }
        }
        last = ""
        publish()
    }

    fun close() {
        if (page == "SETTINGS") saveSettings()
        subscription?.cancel()
        tourneyDuel?.stop()
    }

    /** A left match's page ([CocosLiveRoute.afterLeave]): the Arena's lobby, or the TOURNAMENT page for its duel (Decision 5). */
    fun returnTo(target: String) {
        settingsOverMatch = false
        lobby = target
        page = lobby
        last = ""
        publish()
    }

    fun back(): Boolean = press() != CocosBack.Press.NONE

    /** Back, and what it did ([CocosBack.press]): the system Back plays `ui.back` only when it [CocosBack.Press.MOVED]. */
    fun press(): CocosBack.Press {
        if (page == "MENU") return CocosBack.Press.NONE
        // Decision 5: watching, Back stops watching (the ladder shows); my countdown or live duel blocks it.
        val nav = CocosTournamentBack.navigate(page, tournament)
        val outcome = CocosBack.press(page, nav, table.state.value.phase is TablePhase.Connected)
        when (nav) {
            CocosTournamentBack.Nav.PUBLISH_AND_STAY -> { publish(); return outcome }
            CocosTournamentBack.Nav.STAY -> return outcome
            CocosTournamentBack.Nav.LEAVE -> Unit
        }
        if (outcome == CocosBack.Press.BLOCKED) return outcome // a connected Raid table: LEAVE is the way out
        if (page == "PRESENCE" && mesh?.back() == true) { publish(); return outcome }
        if (page == "RAID" && table.state.value.phase != TablePhase.Idle) table.leave()
        if (page == "SETTINGS") saveSettings()
        val target = backTarget()
        if (page == "TUTORIAL" && target == "TUTORIAL") tutorial = JSONObject(table.balance.tutorialPage(""))
        page = target
        if (settingsOverMatch && (page == "ARENA" || page == TOURNAMENT_PAGE)) {
            settingsOverMatch = false
            CocosReplayBridge.closeMatchSettings()
        }
        publish()
        return CocosBack.Press.MOVED
    }

    private fun backReturns() = CocosBack.Returns(
        board = boardReturn, lobby = lobby, overlay = overlayReturn, presence = presenceReturn,
        backToTutorial = tutorial?.optBoolean("backToTutorial") == true,
    )

    /** The page [back] returns to from this one (and its button's word, [backJson]). */
    private fun backTarget(): String = CocosBack.target(page, backReturns())

    /**
     * This page's back button (`back` in its JSON): the word for where [back] goes, hidden where [back] is blocked
     * (2026-12-17, [CocosBack.forPage]).
     */
    private fun backJson(): JSONObject {
        val state = table.state.value
        val connected = state.phase is TablePhase.Connected
        return CocosBack.forPage(page, backReturns(), raidConnected = connected,
            raidInRoom = connected && (state.inRaid || state.results != null), overMatch = settingsOverMatch)
    }

    /** [snapshot] with this page's back button. */
    private fun withBack(snapshot: String): String = JSONObject(snapshot).put("back", backJson()).toString()

    private fun openSettings(from: String) {
        overlayReturn = from
        page = "SETTINGS"
        readSettings()
    }

    private fun titleTapped(match: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        while (titleTaps.isNotEmpty() && now - titleTaps.first() > 3_000) titleTaps.removeFirst()
        titleTaps.addLast(now)
        if (titleTaps.size == 5) {
            titleTaps.clear()
            settingsOverMatch = match
            // Over a match: back to its page (the tournament duel's is TOURNAMENT).
            openSettings(if (match) (if (tourneyDuel?.running == true) TOURNAMENT_PAGE else "ARENA") else page)
            publish()
        }
    }

    private fun leaveMatchFromSettings() {
        if (settingsOverMatch) {
            settingsOverMatch = false
            CocosReplayBridge.leaveMatchFromSettings()
        }
    }

    private fun saveSettings() {
        if (radios != openedRadios) table.setLocalTransports(radios)
        if (eventDraft != openedEvent) table.setEvent(eventDraft)
        openedRadios = radios
        openedEvent = eventDraft
    }

    private fun readSettings() {
        settingsBackdrop = last.ifEmpty { menuPage() }
        openedRadios = if (service.status.value.started) service.status.value.transportSet else service.savedTransports()
        radios = openedRadios
        radioHint = ""
        openedEvent = table.settings.effective.value.event
        eventDraft = openedEvent
        val bot = table.state.value.bot
        botPanel = bot != null
        botSkill = bot?.skill ?: BotSkill.GOOD
        botClass = bot?.classId ?: "mage"
        nearest = bot?.joinCode == null
        botCode = bot?.joinCode ?: table.state.value.code
    }

    private fun startBot(skill: BotSkill, requestedClass: String, join: String?, remember: Boolean = true) {
        val heroClass = table.balance.classes.firstOrNull { it.id == requestedClass } ?: return
        if (!table.state.value.inRaid) {
            val name = "Bot ${heroClass.name}"
            val existing = roster.state.value.characters.firstOrNull { it.name == name }
            if (existing == null) roster.save(HeroCharacter(name = name, classId = heroClass.id, portraitId = Portraits.ids.random()))
            else roster.select(existing.id)
        }
        table.startBot(skill, heroClass.id, join, remember)
    }

    fun action(id: String) {
        when {
            id == "dismissSettings" -> { if (page == "SETTINGS") back(); return }
            id == "titleTap" && (page == "RAID" || page == "ARENA" || page == TOURNAMENT_PAGE) -> return titleTapped()
            id == "matchTitleTap" && !settingsOverMatch && CocosReplayBridge.hasNavigableMatch() ->
                return titleTapped(match = true)
            id.startsWith("raid/") && page == "RAID" -> {
                val state = table.state.value
                val command = id.removePrefix(CocosRaidScreen.context(state))
                when (command) {
                    "titleTap" -> return titleTapped()
                    "settings" -> openSettings(page)
                    "presence" -> { presenceReturn = page; page = "PRESENCE" }
                    else -> raidActions.handle(id)
                }
                if (id.contains("/aim/") || id.endsWith("/endAim")) return
            }
            page == "PRESENCE" && id == "mesh/close" -> page = presenceReturn
            page == "PRESENCE" && id.startsWith("mesh/") -> mesh?.act(id.removePrefix("mesh/"))
            id == "back" -> back()
            page == "TUTORIAL" && (id.startsWith("learn/") || id.startsWith("learnTick/")) -> {
                var route = id.substringAfter('/')
                val ticking = id.startsWith("learnTick/")
                val previous = tutorial
                if (ticking && (!visible || route != previous?.optString("tick"))) return
                // A cast rebuilds the scene. Keep time across redraws and catch up
                // after a drag so repeated taps cannot stall the Arena bot.
                val now = SystemClock.elapsedRealtime()
                val interval = previous?.optLong("tickMs") ?: 0L
                if (interval > 0 && previous != null && previous.has("tick") && !route.endsWith("/")) {
                    val log = previous.getString("tick").dropLast(1)
                    if (route.startsWith("spar/") && !route.startsWith(log)) return
                    val due = ((now - duelTickAt) / interval).coerceIn(0, 400).toInt()
                    if (ticking && due == 0) return
                    if (route.startsWith(log)) {
                        route = log + ".".repeat(due) + if (ticking) "" else route.removePrefix(log)
                        duelTickAt += due * interval
                    }
                } else duelTickAt = now
                tutorial = CocosRaidScreen.practice(table.balance, JSONObject(table.balance.tutorialPage(route)))
                    .put("reduced", CocosReplayBridge.isReducedEffects())
            }
            page == TOURNAMENT_PAGE && id == CocosTournamentScreen.CODE -> tourneyLobby?.let {
                val dialog = CocosTournamentScreen.teamCodeDialog(it.typed)
                CocosReplayBridge.showTextInput(dialog.field, dialog.title, dialog.initial, dialog.hint, dialog.maxLength,
                    dialog.allCaps, dialog.codeKeyboard, dialog.submitAction)
            }
            page == TOURNAMENT_PAGE && id.startsWith("tourney/") -> tourneyLobby?.act(id, roster.state.value.selected)
            page == "CODES" && (id.startsWith("prize/") || id.startsWith("copy/prize/")) -> {
                val hash = id.substringAfterLast('/')
                val hero = roster.state.value.selected?.id ?: return
                val claim = history.orEmpty().find { it.heroId == hero && ClaimHashes.get(it.code) == hash } ?: return
                val records = service.stats?.data?.value ?: StatsRecords()
                if (!StatsModels.codeRow(claim, hash, records).showCode) return
                if (id.startsWith("copy/")) CocosReplayBridge.copyPrizeCode(claim.code)
                else expandedHash = if (expandedHash == hash) null else hash
            }
            page == "SETTINGS" && id == "clearPlayers" -> CocosReplayBridge.confirmClearPlayers {
                if (page == "SETTINGS" && subscription?.isActive == true) {
                    saveSettings()
                    leaveMatchFromSettings()
                    table.stopBot()
                    if (table.state.value.phase != TablePhase.Idle) table.leave()
                    if (arena.state.value.phase != ArenaPhase.Lobby) arena.leave()
                    // The tournament withdraws the old id's entries before the table uses the new id.
                    CocosClearPlayers.run(roster, CocosPrefsStore(prefs), tournament) { table.resetPlayer() }
                    draft = HeroCharacter(name = "", classId = "warrior", portraitId = Portraits.ids.random())
                    triedSave = false
                    lobby = "MENU"
                    page = "HERO"
                    publish()
                }
            }
            page == "SETTINGS" && id == "codes" -> {
                saveSettings()
                boardReturn = "SETTINGS"
                page = "CODES"
            }
            page == "SETTINGS" && id == "leaderboard" -> {
                saveSettings()
                boardReturn = "SETTINGS"
                page = "LEADERBOARDS"
                allTime = false
            }
            page == "LEADERBOARDS" && (id == "thisEvent" || id == "allTime") -> allTime = id == "allTime"
            page == "MENU" -> {
                val item = cocosMenuItems(tournament != null).firstOrNull { it.name == id && it.opens } ?: return
                overlayReturn = "MENU"
                presenceReturn = "MENU"
                page = item.name
                if (page == "TUTORIAL") tutorial = JSONObject(table.balance.tutorialPage(""))
                if (page == "LEADERBOARDS") {
                    boardReturn = "MENU"
                    allTime = false
                }
                if (page == "SETTINGS") readSettings()
                if (page == "RAID" || page == "ARENA" || page == TOURNAMENT_PAGE) lobby = page
            }
            (id == "new" || id.startsWith("edit/")) && (page == "ARENA" || tournamentShelf() ||
                page == "RAID" && table.state.value.phase !is TablePhase.Connected) -> {
                draft = roster.state.value.characters.find { it.id == id.removePrefix("edit/") }
                    ?: HeroCharacter(name = "", classId = "warrior", portraitId = Portraits.ids.random())
                triedSave = false
                page = "HERO"
            }
            id.startsWith("select/") && (page == "ARENA" || tournamentShelf() || page == "RAID" &&
                table.state.value.phase !is TablePhase.Connected) -> roster.select(id.substringAfter('/'))
            id.startsWith("class/") -> draft = draft.copy(classId = id.substringAfter('/'))
            id.startsWith("portrait/") -> draft = draft.copy(portraitId = id.substringAfter('/').toInt())
            id == "name" -> {
                CocosReplayBridge.showTextInput("name", "Hero name", draft.name, "Hero name", PlayerNames.MAX_LENGTH, false)
            }
            id == "save" && page == "HERO" -> {
                triedSave = true
                if (PlayerNames.problem(draft.name) == null) {
                    roster.save(draft.copy(name = draft.name.trim()))
                    page = lobby
                }
            }
            id == "delete" && page == "HERO" && roster.state.value.characters.size > 1 -> {
                roster.delete(draft.id)
                page = lobby
            }
            id == "code" -> CocosReplayBridge.showTextInput("code", "Host code", table.state.value.code, "CODE", 4, true)
            id == "enterRaid" && canJoin() -> table.join()
            id == "leaveRaid" -> table.leave()
            id == "create" && arena.online.value && roster.state.value.selected != null -> startMatch { arena.create() }
            id.startsWith("match/") && roster.state.value.selected != null -> {
                val match = arena.state.value.openMatches.find { it.matchId == id.substringAfter('/') && it.joinable } ?: return
                startMatch { arena.join(match) }
            }
            page == "SETTINGS" && id.startsWith("radio/") -> {
                val available = service.status.value.transportsAvailable
                val next = when (id) {
                    "radio/wifi" -> if (available.wifi) radios.copy(wifi = !radios.wifi) else return
                    "radio/p2p" -> if (available.p2pWifi) radios.copy(p2pWifi = !radios.p2pWifi) else return
                    "radio/ble" -> if (available.bluetooth) radios.copy(bluetooth = !radios.bluetooth) else return
                    else -> return
                }
                radioHint = if (next.count == 0) "Keep at least one on, or this device can't reach anyone." else ""
                if (next.count > 0) radios = next
            }
            page == "SETTINGS" && id == "mesh" -> {
                saveSettings()
                presenceReturn = "SETTINGS"
                page = "PRESENCE"
            }
            page == "SETTINGS" && id == "human" -> {
                botPanel = false
                if (table.state.value.botActive) table.stopBot()
            }
            page == "SETTINGS" && id == "bot" -> botPanel = true
            page == "SETTINGS" && id.startsWith("skill/") -> BotSkill.entries.find { it.name == id.substringAfter('/') }?.let { botSkill = it }
            page == "SETTINGS" && id.startsWith("botClass/") -> table.balance.classes.find { it.id == id.substringAfter('/') }?.let { botClass = it.id }
            page == "SETTINGS" && id == "nearest" -> nearest = true
            page == "SETTINGS" && id == "chooseCode" -> nearest = false
            page == "SETTINGS" && id == "botCode" -> {
                nearest = false
                CocosReplayBridge.showTextInput("botCode", "Host code", botCode, "CODE", 4, true)
            }
            page == "SETTINGS" && id == "startBot" && botPanel && (nearest || botCode.length == 4) -> {
                saveSettings()
                leaveMatchFromSettings()
                startBot(botSkill, botClass, botCode.takeUnless { nearest })
                page = "RAID"
            }
            page == "SETTINGS" && id == "eventOn" -> eventDraft = eventDraft.copy(enabled = true)
            page == "SETTINGS" && id == "eventOff" -> eventDraft = eventDraft.copy(enabled = false)
            page == "SETTINGS" && id == "eventName" -> CocosReplayBridge.showTextInput("eventName", "Event name",
                eventDraft.name, "Event name", EventSettings.MAX_LENGTH, false)
            id.startsWith("sound/") -> CocosSoundSection.apply(id, table.settings.effective.value.sound)?.let { table.setSound(it) }
            id.startsWith("effects/") -> EffectsChoice.fromArg(id.substringAfter('/'))?.let {
                table.setEffects(it)
                CocosReplayBridge.setEffectsChoice(it.name)
            }
            id == "permissions" -> CocosReplayBridge.requestPermissions()
        }
        publish()
    }

    /** Each key of a filtered dialog (the TEAM CODE field): the shared rule's letters only. */
    fun filterInput(field: String, value: String): String = CocosTournamentScreen.filterInput(field, value)

    /** The tournament lobby's hero shelf shows (no ladder yet): its taps pick and edit heroes as on the other lobbies. */
    private fun tournamentShelf() = page == TOURNAMENT_PAGE &&
        tournament?.let { CocosTournamentScreen.showsShelf(it.state.value, it.match.value) } == true

    fun input(field: String, value: String, submitted: Boolean) {
        if (!submitted) return
        if (page == "SETTINGS" && field == "eventName") eventDraft = eventDraft.copy(name = value.trim().take(EventSettings.MAX_LENGTH))
        if (page == "SETTINGS" && field == "botCode") botCode = value.uppercase().filter { it in 'A'..'Z' }.take(4)
        if (field == "name" && page == "HERO") draft = draft.copy(name = PlayerNames.clean(value))
        if (field == CocosTournamentScreen.TEAM_CODE_FIELD && page == TOURNAMENT_PAGE) tourneyLobby?.input(value, submitted)
        if (field == "code" && page == "RAID") {
            table.setCode(value)
            if (canJoin()) table.join()
        }
        publish()
    }

    private fun canJoin() = roster.state.value.selected != null && service.status.value.started &&
        table.state.value.code.length == 4 && table.state.value.phase !is TablePhase.Connected

    private fun joinPanel(): JSONObject {
        val state = table.state.value
        val status = service.status.value
        val host = table.hub?.state?.value?.peers?.find { it.peerKey == state.hostPeerKey }
        val connected = host?.openTopics?.contains(StreamTopic.CTRL) == true
        val phaseText = when (val phase = state.phase) {
            TablePhase.Idle -> if (status.started) "Enter the code on the host screen." else "Starting Ditto…"
            is TablePhase.LookingUp -> "Looking for table ${phase.code}…"
            is TablePhase.Connecting -> if (connected) "Connected, waiting for Welcome…" else "Found the host, connecting…"
            is TablePhase.Connected -> if (connected)
                "Connected · ${host.rttMs?.let { "$it ms" } ?: "—"} · ${describeLinks(host.transports)}" else "Reconnecting…"
        }
        return JSONObject().put("code", state.code).put("canJoin", canJoin()).put("phase", phaseText)
            .put("connected", connected).put("error", state.error ?: status.error.orEmpty()).put("heroes", heroShelf())
    }

    private fun heroShelf(): JSONArray {
        val shelf = roster.state.value
        val heroes = JSONArray()
        shelf.characters.forEach { hero ->
            heroes.put(JSONObject().put("id", hero.id).put("name", hero.name)
                .put("face", CocosArenaAssets.portrait(hero.portraitId))
                .put("rim", CocosArenaAssets.portraitColor(hero.portraitId).toInt(16))
                .put("class", table.balance.classes.find { it.id == hero.classId }?.name ?: hero.classId)
                .put("icon", "icons/class_${hero.classId}.png").put("selected", hero.id == shelf.selected?.id))
        }
        return heroes
    }

    private fun arenaLobby(): JSONObject {
        val state = arena.state.value
        val matches = JSONArray()
        for (match in state.openMatches) {
            matches.put(JSONObject().put("id", match.matchId).put("name", match.creatorName)
                .put("detail", "${match.creatorClass.replaceFirstChar { it.uppercase() }} · match ${match.matchId}")
                .put("face", CocosArenaAssets.portrait(match.creatorPortrait)).put("joinable", match.joinable))
        }
        val online = arena.online.value
        val lines = ArenaMessage.lines(ArenaMessagePhase.LOBBY, ArenaStage.pick(state.seed, arena.stageOverride), 0, null, null,
            openCount = matches.length())
        return JSONObject().put("heroes", heroShelf()).put("hasHero", roster.state.value.selected != null)
            .put("online", online).put("offline", if (online) "" else ArenaOffline.line(service.status.value.error))
            .put("message", JSONArray(lines)).put("matches", matches).put("error", state.error.orEmpty())
    }

    private fun publish() {
        pageFlow.value = page
        tournamentGate?.pageShown(page, under = when (page) { "HERO" -> lobby; "SETTINGS" -> overlayReturn; else -> null })
        syncTourneyDuel()
        mesh = if (page == "PRESENCE") mesh ?: CocosMeshScreen() else null
        observeMesh.value = visible && page == "PRESENCE"
        val hero = roster.state.value.selected?.id.takeIf { page == "CODES" }
        if (codesHero.value != hero) {
            history = null
            expandedHash = null
            codesHero.value = hero
        }
        if (page == "CODES") {
            emit(withBack(myCodesPage(hero, history, service.stats?.data?.value ?: StatsRecords(), expandedHash)))
            return
        }
        val tableState = table.state.value
        if (page == "RAID" && tableState.phase is TablePhase.Connected) {
            val host = table.hub?.state?.value?.peers?.find { it.peerKey == tableState.hostPeerKey }
            if (host?.openTopics?.contains(StreamTopic.CTRL) == true) {
                val claimRow = tableState.runClaim?.let { claim ->
                    StatsModels.codeRow(claim, ClaimHashes.get(claim.code), service.stats?.data?.value ?: StatsRecords())
                }
                emit(CocosRaidScreen.build(tableState, host, table.balance, raidActions.selected,
                    SystemClock.elapsedRealtime(), CocosReplayBridge.isReducedEffects(), claimRow, raidActions.watching, raidActions.dropHint,
                    stillMonsterArt = table.settings.effective.value.effects == EffectsChoice.REDUCED))
                return
            }
        }
        val rows = JSONArray()
        fun row(text: String, id: String = "", asset: String = "", enabled: Boolean = true) {
            rows.put(JSONObject().put("text", text).put("action", id).put("asset", asset).put("enabled", enabled))
        }
        val title = when (page) {
            "TUTORIAL" -> {
                emit(requireNotNull(tutorial).put("page", page).put("back", backJson()).toString())
                return
            }
            "MENU" -> {
                emit(menuPage())
                return
            }
            "RAID" -> {
                if (tableState.phase is TablePhase.Connected) {
                    row("Reconnecting to table ${tableState.code}…")
                    row("LEAVE", "leaveRaid")
                }
                MainMenu.Screen.RAID.header!!
            }
            "ARENA" -> MainMenu.Screen.ARENA.header!!
            TOURNAMENT_PAGE -> {
                emit(tournamentPage())
                return
            }
            "HERO" -> {
                arena.balance.classes.forEach { row(it.name, "class/${it.id}", "icons/class_${it.id}.png", it.id != draft.classId) }
                Portraits.ids.forEach { row(Portraits.name(it), "portrait/$it", CocosArenaAssets.portrait(it), it != draft.portraitId) }
                roster.state.value.characters.find { it.id == draft.id }?.let { "THE BOOK OF ${it.name.uppercase()}" } ?: "A NEW HERO"
            }
            "SETTINGS" -> {
                // The sheet leaves the menu mounted. Update both the live scene and
                // the snapshot used on resize, even if the sheet itself hasn't changed.
                if (overlayReturn == "MENU") {
                    val menu = menuPage()
                    if (menu != settingsBackdrop) {
                        settingsBackdrop = menu
                        CocosReplayBridge.updateMenuBehindSettings(menu)
                    }
                }
                emit(settingsPage())
                return
            }
            "PRESENCE" -> {
                emit(requireNotNull(mesh).page(service.deviceCode, CocosReplayBridge.isReducedEffects(), backJson()))
                return
            }
            "LEADERBOARDS" -> {
                val event = table.settings.effective.value.event.eventName
                emit(withBack(leaderboardPage(service.stats?.data?.value ?: StatsRecords(), event, allTime)))
                return
            }
            else -> error("Unknown player page $page")
        }
        val snapshot = JSONObject().put("page", page).put("title", title).put("rows", rows).put("device", service.deviceCode)
            .put("back", backJson())
            .apply {
                if (page == "RAID" && tableState.phase !is TablePhase.Connected) put("join", joinPanel())
                if (page == "ARENA") put("arenaLobby", arenaLobby())
                if (page == "HERO") {
                    put("heroName", draft.name)
                    put("nameHint", (if (triedSave) PlayerNames.problem(draft.name) else null) ?: "Up to ${PlayerNames.MAX_LENGTH} letters. Everyone at the table sees it.")
                    put("face", Portraits.name(draft.portraitId))
                    put("canDelete", roster.state.value.characters.size > 1 && roster.state.value.characters.any { it.id == draft.id })
                }
            }.toString()
        emit(snapshot)
    }

    /** The tournament page (CocosTournamentScreen's blocks under the lobby header; C++ `player::tournamentPage`). */
    private fun tournamentPage(): String {
        val t = tournament ?: return JSONObject().put("page", page).put("title", MainMenu.Screen.TOURNAMENT.header)
            .put("rows", JSONArray()).put("device", service.deviceCode).toString()
        val hero = roster.state.value.selected
        val blocks = CocosTournamentScreen.page(t.state.value, hasHero = hero != null, typed = tourneyLobby?.typed.orEmpty(),
            heroes = Json.parseToJsonElement(heroShelf().toString()).jsonArray, missingPermissions = missingPermissions(),
            match = t.match.value, watchRow = t.duel.duel.value.watchRow)
        return JSONObject().put("page", page).put("title", MainMenu.Screen.TOURNAMENT.header).put("rows", JSONArray())
            .put("device", service.deviceCode).put("tournament", JSONObject(blocks.toString())).toString()
    }

    private fun settingsPage(): String {
        val status = service.status.value
        val state = table.state.value
        val sections = JSONArray()
        var rows = JSONArray()
        fun section(title: String) {
            rows = JSONArray()
            sections.put(JSONObject().put("title", title).put("rows", rows))
        }
        fun cell(text: String, action: String = "", hint: String = "", selected: Boolean = false,
                 enabled: Boolean = true, icon: String = "") = JSONObject().put("text", text)
            .put("action", action).put("hint", hint).put("selected", selected).put("enabled", enabled).put("icon", icon)
        fun controls(style: String, vararg cells: JSONObject) {
            rows.put(JSONObject().put("style", style).put("cells", JSONArray(cells.toList())))
        }
        fun note(text: String) = controls("note", cell(text))
        fun radio(name: String, id: String, detail: String, on: Boolean, available: Boolean, icon: String) =
            controls("radio", cell(name, "radio/$id", detail, on, available, "icons/$icon.png"))

        section("NETWORK")
        note("Choose which radios this device uses to find other players. Turn some off to see how each one performs.")
        if (state.transportsSetByHost)
            note("The host switched the whole table to ${status.transportSet.label}. Your choice applies when you close this.")
        val available = status.transportsAvailable
        radio("Wi-Fi", "wifi", "Shared Wi-Fi network. Fastest when everyone is on the same access point.",
            radios.wifi, available.wifi, "net_wifi")
        radio("P2P Wi-Fi", "p2p", "Only communicates with devices on the same platform (Apple or Android).",
            radios.p2pWifi, available.p2pWifi, "net_p2p")
        radio("Bluetooth", "ble", "Bluetooth LE. Slower, but works anywhere and between iPhone and Android.",
            radios.bluetooth, available.bluetooth, "net_bluetooth")
        if (radioHint.isNotEmpty()) note(radioHint)
        val opponentKey = arena.state.value.opponent?.peerKey
        val opponent = arena.hub?.state?.value?.peers?.find { it.peerKey == opponentKey }
        val host = table.hub?.state?.value?.peers?.find { it.peerKey == state.hostPeerKey }
        val peer = opponent ?: host
        if (peer != null) {
            val title = "${if (opponent != null) "OPPONENT" else "HOST"} · ${peer.deviceName}"
            val rates = "median ${peer.rttMedianMs ?: "—"} ms · control ${peer.receivedPerSec[StreamTopic.CTRL] ?: 0}/s · live ${peer.receivedPerSec[StreamTopic.LIVE] ?: 0}/s"
            controls("peer", cell(title, hint = describeLinks(peer.transports)).put("rtt", "${peer.rttMs ?: "—"} ms")
                .put("rates", rates).put("history", JSONArray(peer.rttHistory)).put("connected", StreamTopic.CTRL in peer.openTopics))
        }
        section("GRAPHICS")
        val effect = table.settings.effective.value.effects
        note("GAME MODE · ${CocosReplayBridge.gameModeName()} · ${if (CocosReplayBridge.isReducedEffects()) "Reduced" else "Full"} effects${if (CocosReplayBridge.animationsOff()) " (Remove animations is on)" else ""}")
        controls("picks", *EffectsChoice.entries.map { cell(it.name, "effects/${it.name}", it.hint, selected = it == effect) }.toTypedArray())
        note("Auto follows Game Mode. Remove animations always means fewer. ${EffectsChoice.FOOTER}")
        section(SoundText.SECTION)
        for (row in CocosSoundSection.rows(table.settings.effective.value.sound))
            controls(row.style, *row.cells.map { cell(it.text, it.action, selected = it.selected, enabled = it.enabled) }.toTypedArray())
        section("PLAYER")
        controls("picks", cell("HUMAN", "human", "a person plays", !botPanel), cell("BOT", "bot", "plays by itself", botPanel))
        state.bot?.let { note("BOT ON · ${it.skill.name} ${table.balance.heroClass(it.classId).name.uppercase()}") }
        if (botPanel) {
            note("This phone joins a table and plays by itself, for demos with one person. It's a real Ditto peer.")
            controls("label", cell("SKILL"))
            controls("picks", cell("CASUAL", "skill/CASUAL", "slow, misses", botSkill == BotSkill.CASUAL),
                cell("GOOD", "skill/GOOD", "combos, saves", botSkill == BotSkill.GOOD),
                cell("EXPERT", "skill/EXPERT", "fast, sharp", botSkill == BotSkill.EXPERT))
            controls("label", cell("CLASS"))
            controls("picks", *table.balance.classes.map { cell(it.name.uppercase(), "botClass/${it.id}", it.role, it.id == botClass) }.toTypedArray())
            controls("label", cell("JOIN"))
            controls("picks", cell("NEAREST", "nearest", "table in its lobby", nearest), cell("CODE", "chooseCode", "type it below", !nearest))
            if (!nearest) controls("buttons", cell(botCode.ifEmpty { "ENTER CODE" }, "botCode"))
            controls("buttons", cell(if (state.botActive) "RESTART BOT" else "START BOT", "startBot", enabled = nearest || botCode.length == 4))
        }
        section("EVENT")
        note("Optional. The event name goes on your Arena matches. At a table, the host's event is used.")
        controls("picks", cell("OFF", "eventOff", "no event", !eventDraft.enabled), cell("ON", "eventOn", "name the event", eventDraft.enabled))
        if (eventDraft.enabled) controls("buttons", cell(eventDraft.name.ifBlank { "EVENT NAME" }, "eventName"))
        state.tableEventText?.let { note("At this table: $it") }

        section("PRIZES")
        note("Your prize codes from past runs and Arena matches, and the event leaderboard.")
        controls("buttons", cell("MY CODES", "codes"), cell("LEADERBOARD", "leaderboard"))
        section("CLEAR PLAYERS")
        note("For shared booth devices: removes every hero on this phone, the selected hero and its saved prize codes, leaves the table or Arena match and turns bot mode off. Network and event settings stay.")
        controls("buttons", cell("CLEAR PLAYERS FROM DEVICE", "clearPlayers"))
        section("EXTRAS")
        note("THIS DEVICE · #${service.deviceCode} · ${status.mode.uppercase()}")
        controls("buttons", cell("MESH GRAPH", "mesh"))
        controls("buttons", cell("NETWORK PERMISSIONS", "permissions"))
        return JSONObject().put("page", "SETTINGS").put("sdk", status.sdkVersion).put("sections", sections)
            .put("back", backJson()).toString()
    }

    fun menuMotionChanged() {
        if (scope != null && (page == "MENU" || (page == "SETTINGS" && overlayReturn == "MENU"))) publish()
    }

    private fun menuPage(): String {
        // As with monster art, standard Game Mode can keep the low-rate loop.
        val effects = table.settings.effective.value.effects
        val still = CocosReplayBridge.animationsOff() || effects == EffectsChoice.REDUCED ||
            (effects == EffectsChoice.AUTO && CocosReplayBridge.batteryMode())
        val rows = JSONArray()
        cocosMenuItems(tournament != null).forEach {
            rows.put(JSONObject().put("text", it.title).put("action", it.name)
                .put("asset", "icons/${it.icon}.png").put("enabled", true))
        }
        return JSONObject().put("page", "MENU").put("still", still).put("title", "").put("rows", rows)
            .put("clientVersion", "Client v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
            .put("device", service.deviceCode).toString()
    }

    /**
     * Task 5: the tournament duel follows the page and the match (on TOURNAMENT, or under System Configuration opened over
     * it); when it stops, the page is sent again (the renderer dropped it while the duel showed).
     */
    private fun syncTourneyDuel() {
        val duel = tourneyDuel ?: return
        val t = tournament ?: return
        val shown = if (page == "SETTINGS" && settingsOverMatch && overlayReturn == TOURNAMENT_PAGE) TOURNAMENT_PAGE else page
        val s = scope ?: return
        if (duel.sync(duel.shows(shown, t.state.value, t.match.value), s)) last = ""
    }

    private fun emit(snapshot: String) {
        if (last != snapshot) {
            last = snapshot
            CocosReplayBridge.publishPage(snapshot, overMatch = settingsOverMatch)
        }
    }
}


/** Uses the same rankings and tie-breaks as the Compose player. Cocos supplies layout and input. */
internal fun leaderboardPage(records: StatsRecords, event: String?, allTime: Boolean): String {
    val boards = StatsModels.boards(records, event, allTime)
    val sections = JSONArray()
    fun entry(rank: Int, name: String, value: String, detail: String, portrait: Int? = null) =
        JSONObject().put("rank", rank).put("name", name).put("value", value).put("detail", detail)
            .put("portrait", portrait?.let(CocosArenaAssets::portrait).orEmpty())
    fun section(title: String, entries: List<JSONObject>) {
        if (entries.isNotEmpty()) sections.put(JSONObject().put("title", title).put("entries", JSONArray(entries)))
    }
    fun player(p: PlayerRank) = entry(p.rank, p.name, NumberText.grouped(p.value),
        listOf(StatsModels.whenText(p.playedAtMs), p.tableLabel, RunLabel.word(p.difficulty))
            .filter(String::isNotEmpty).joinToString(" · "), p.portraitId)

    for (board in boards.teams) section("TOP TEAMS · ${RunLabel.title(board.difficulty)}", board.teams.take(10).map { team ->
        entry(team.rank, StatsModels.team(team.names), NumberText.grouped(team.score),
            listOf(StatsModels.whenText(team.playedAtMs), team.tableLabel).filter(String::isNotEmpty).joinToString(" · "))
    })
    section("TOP DAMAGE", boards.damage.take(10).map(::player))
    section("TOP HEALING", boards.healing.take(10).map(::player))
    section("ARENA · MOST WINS", boards.arena.take(10).map { a ->
        val matches = if (a.matches == 1) "match" else "matches"
        entry(a.rank, a.name, "${NumberText.grouped(a.wins)} W",
            "${NumberText.grouped(a.matches)} $matches · ${a.winPercent}% wins · last ${StatsModels.whenText(a.lastPlayedAtMs)}", a.portraitId)
    })
    return JSONObject().put("page", "LEADERBOARDS").put("event", event.orEmpty().uppercase())
        .put("allTime", allTime || event == null).put("sections", sections).toString()
}
