package com.ditto.runeraid.cocos

import android.os.SystemClock
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.net.EventSettings
import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.ArenaOffline
import com.ditto.runeraid.net.ArenaPhase
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.CharacterRoster
import com.ditto.runeraid.net.DittoService
import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.HeroCharacter
import com.ditto.runeraid.net.PlayerMetadata
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.net.StreamTopic
import com.ditto.runeraid.net.describeLinks
import com.ditto.runeraid.net.TableClient
import com.ditto.runeraid.net.TablePhase
import com.ditto.runeraid.rules.PlayerNames
import com.ditto.runeraid.stats.PlayerRank
import com.ditto.runeraid.stats.RunLabel
import com.ditto.runeraid.rules.NumberText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Routes and commands run on the main thread. Cocos draws immutable snapshots on its GL thread. */
internal class PlayerNavigation(
    private val table: TableClient,
    private val arena: ArenaClient,
    private val service: DittoService,
    private val roster: CharacterRoster,
    private val startMatch: (() -> Unit) -> Unit,
) {
    private val raidActions = CocosRaidActions(table)
    private var page = "MENU"
    private var overlayReturn = "MENU"
    private var boardReturn = "MENU"
    private var allTime = false
    private var botPanel = false
    private var botSkill = BotSkill.GOOD
    private var botClass = "mage"
    private var nearest = true
    private var botCode = ""
    private var lobby = "RAID"
    private var draft = HeroCharacter(name = "", classId = "warrior", portraitId = 1)
    private var triedSave = false
    private var subscription: Job? = null
    private var last = ""

    fun open(scope: CoroutineScope, extras: LaunchExtras) {
        subscription?.cancel()
        page = when {
            extras.openMesh -> "PRESENCE"
            extras.openConfig -> "SETTINGS"
            extras.statsScreen == "leaderboard" -> "LEADERBOARDS"
            extras.joinCode != null || table.state.value.phase != TablePhase.Idle -> "RAID"
            else -> "MENU"
        }
        readBotSettings()
        if (extras.autoAim) table.autoAim = true
        if (extras.autoPlay && extras.arena == null) {
            startBot(BotSkill.GOOD, extras.classId ?: table.state.value.classId, extras.joinCode, remember = false)
            if (page == "MENU") page = "RAID"
        }
        if (extras.joinCode != null && extras.arena == null && table.state.value.phase == TablePhase.Idle) {
            table.setCode(extras.joinCode)
            if (table.state.value.code.length == 4) table.join()
        }
        subscription = scope.launch(Dispatchers.Main.immediate) {
            launch {
                combine(table.state, arena.state) { raid, match ->
                    val place = when {
                        match.phase != ArenaPhase.Lobby -> PlayerMetadata.Place.ARENA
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
                combine(table.state, arena.state) { raid, match ->
                    raid.botActive || raid.phase is TablePhase.Connected || match.phase != ArenaPhase.Lobby
                }.distinctUntilChanged().collect { CocosReplayBridge.setKeepScreenOn(it) }
            }
            launch { roster.state.collect { publish() } }
            launch {
                table.state.collect {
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
                            ?.distinctUntilChanged()?.collect { if (page == "RAID") publish() }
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
            launch { table.settings.effective.collect { if (page == "SETTINGS" || page == "LEADERBOARDS") publish() } }
            launch { service.status.collectLatest {
                publish()
                service.stats?.data?.collect { if (page == "LEADERBOARDS" || (page == "RAID" && table.state.value.runClaim != null)) publish() }
            } }
        }
        last = ""
        publish()
    }

    fun close() { subscription?.cancel() }

    fun returnToArena() {
        lobby = "ARENA"
        page = lobby
        last = ""
        publish()
    }

    fun back(): Boolean {
        if (page == "MENU") return false
        if (page == "RAID") {
            if (table.state.value.phase is TablePhase.Connected) return true
            if (table.state.value.phase != TablePhase.Idle) table.leave()
        }
        page = when (page) {
            "LEADERBOARDS" -> boardReturn
            "HERO" -> lobby
            "SETTINGS", "PRESENCE" -> overlayReturn
            else -> "MENU"
        }
        publish()
        return true
    }

    private fun readBotSettings() {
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
            id.startsWith("raid/") && page == "RAID" -> {
                val state = table.state.value
                val command = id.removePrefix(CocosRaidScreen.context(state))
                if (command == "settings" || command == "presence") {
                    overlayReturn = page
                    page = if (command == "settings") "SETTINGS" else "PRESENCE"
                    if (page == "SETTINGS") readBotSettings()
                } else raidActions.handle(id)
                if (id.contains("/aim/") || id.endsWith("/endAim")) return
            }
            id == "back" -> back()
            page == "SETTINGS" && id == "leaderboard" -> {
                boardReturn = "SETTINGS"
                page = "LEADERBOARDS"
                allTime = false
            }
            page == "LEADERBOARDS" && (id == "thisEvent" || id == "allTime") -> allTime = id == "allTime"
            page == "MENU" -> {
                val item = MainMenu.Item.entries.firstOrNull { it.name == id && it.opens } ?: return
                overlayReturn = "MENU"
                page = item.name
                if (page == "LEADERBOARDS") {
                    boardReturn = "MENU"
                    allTime = false
                }
                if (page == "SETTINGS") readBotSettings()
                if (page == "RAID" || page == "ARENA") lobby = page
            }
            (id == "new" || id.startsWith("edit/")) && (page == "ARENA" ||
                page == "RAID" && table.state.value.phase !is TablePhase.Connected) -> {
                draft = roster.state.value.characters.find { it.id == id.removePrefix("edit/") }
                    ?: HeroCharacter(name = "", classId = "warrior", portraitId = Portraits.ids.random())
                triedSave = false
                page = "HERO"
            }
            id.startsWith("select/") && (page == "ARENA" || page == "RAID" &&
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
            page == "SETTINGS" && id == "human" -> {
                botPanel = false
                if (table.state.value.botActive) table.stopBot()
            }
            page == "SETTINGS" && id == "bot" -> botPanel = true
            page == "SETTINGS" && id.startsWith("skill/") -> BotSkill.entries.find { it.name == id.substringAfter('/') }?.let { botSkill = it }
            page == "SETTINGS" && id.startsWith("botClass/") -> table.balance.classes.find { it.id == id.substringAfter('/') }?.let { botClass = it.id }
            page == "SETTINGS" && id == "nearest" -> nearest = true
            page == "SETTINGS" && id == "botCode" -> {
                nearest = false
                CocosReplayBridge.showTextInput("botCode", "Host code", botCode, "CODE", 4, true)
            }
            page == "SETTINGS" && id == "startBot" && botPanel && (nearest || botCode.length == 4) -> {
                startBot(botSkill, botClass, botCode.takeUnless { nearest })
                page = "RAID"
            }
            page == "SETTINGS" && id == "eventToggle" -> {
                val event = table.settings.effective.value.event
                table.setEvent(event.copy(enabled = !event.enabled))
            }
            page == "SETTINGS" && id == "eventName" -> CocosReplayBridge.showTextInput("eventName", "Event name",
                table.settings.effective.value.event.name, "Event name", EventSettings.MAX_LENGTH, false)
            id.startsWith("effects/") -> EffectsChoice.fromArg(id.substringAfter('/'))?.let {
                table.setEffects(it)
                CocosReplayBridge.setEffectsChoice(it.name)
            }
            id == "permissions" -> CocosReplayBridge.requestPermissions()
        }
        publish()
    }

    fun input(field: String, value: String, submitted: Boolean) {
        if (!submitted) return
        if (page == "SETTINGS" && field == "eventName") table.setEvent(table.settings.effective.value.event.copy(name = value.trim().take(EventSettings.MAX_LENGTH)))
        if (page == "SETTINGS" && field == "botCode") botCode = value.uppercase().filter { it in 'A'..'Z' }.take(4)
        if (field == "name" && page == "HERO") draft = draft.copy(name = PlayerNames.clean(value))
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
        val shelf = roster.state.value
        val heroes = JSONArray()
        shelf.characters.forEach { hero ->
            heroes.put(JSONObject().put("id", hero.id).put("name", hero.name)
                .put("face", CocosArenaAssets.portrait(hero.portraitId))
                .put("class", table.balance.classes.find { it.id == hero.classId }?.name ?: hero.classId)
                .put("icon", "icons/class_${hero.classId}.png").put("selected", hero.id == shelf.selected?.id))
        }
        return JSONObject().put("code", state.code).put("canJoin", canJoin()).put("phase", phaseText)
            .put("connected", connected).put("error", state.error ?: status.error.orEmpty()).put("heroes", heroes)
    }

    private fun publish() {
        val tableState = table.state.value
        if (page == "RAID" && tableState.phase is TablePhase.Connected) {
            val host = table.hub?.state?.value?.peers?.find { it.peerKey == tableState.hostPeerKey }
            if (host?.openTopics?.contains(StreamTopic.CTRL) == true) {
                val claimRow = tableState.runClaim?.let { claim ->
                    StatsModels.codeRow(claim, ClaimHashes.get(claim.code), service.stats?.data?.value ?: StatsRecords())
                }
                emit(CocosRaidScreen.build(tableState, host, table.balance, raidActions.selected,
                    SystemClock.elapsedRealtime(), CocosReplayBridge.isReducedEffects(), claimRow))
                return
            }
        }
        val rows = JSONArray()
        fun row(text: String, id: String = "", asset: String = "", enabled: Boolean = true) {
            rows.put(JSONObject().put("text", text).put("action", id).put("asset", asset).put("enabled", enabled))
        }
        val selected = roster.state.value.selected
        val status = service.status.value
        val title = when (page) {
            "MENU" -> {
                MainMenu.Item.entries.forEach { row(it.title, it.name, "icons/${it.icon}.png") }
                ""
            }
            "RAID" -> {
                if (tableState.phase is TablePhase.Connected) {
                    row("Reconnecting to table ${tableState.code}…")
                    row("LEAVE", "leaveRaid")
                }
                MainMenu.Screen.RAID.header!!
            }
            "ARENA" -> {
                if (roster.state.value.characters.isEmpty()) row("Every adventure starts with a hero.")
                else row("YOUR HEROES")
                for (hero in roster.state.value.characters) {
                    row(hero.name, "select/${hero.id}", CocosArenaAssets.portrait(hero.portraitId))
                    if (hero.id == selected?.id) row("Edit ${hero.name}", "edit/${hero.id}")
                }
                row(if (selected == null) "CREATE YOUR HERO" else "NEW HERO", "new")
                row("CREATE A 1V1 MATCH", "create", enabled = selected != null && arena.online.value)
                row("CREATE A 2V2 MATCH")
                if (!arena.online.value && status.error != null) row(ArenaOffline.line(status.error))
                row("OPEN MATCHES NEARBY")
                if (arena.state.value.openMatches.isEmpty()) row("None yet…")
                arena.state.value.openMatches.forEach { match ->
                    row(if (match.joinable) match.creatorName else "${match.creatorName} · needs update",
                        "match/${match.matchId}", CocosArenaAssets.portrait(match.creatorPortrait), match.joinable && selected != null)
                }
                MainMenu.Screen.ARENA.header!!
            }
            "HERO" -> {
                arena.balance.classes.forEach { row(it.name, "class/${it.id}", "icons/class_${it.id}.png", it.id != draft.classId) }
                Portraits.ids.forEach { row(Portraits.name(it), "portrait/$it", CocosArenaAssets.portrait(it), it != draft.portraitId) }
                roster.state.value.characters.find { it.id == draft.id }?.let { "THE BOOK OF ${it.name.uppercase()}" } ?: "A NEW HERO"
            }
            "SETTINGS" -> {
                row("EFFECTS")
                EffectsChoice.entries.forEach { row(it.name, "effects/${it.name}", enabled = it != table.settings.effective.value.effects) }
                row("PLAYER")
                row("HUMAN", "human", enabled = botPanel)
                row("BOT", "bot", enabled = !botPanel)
                if (botPanel) {
                    row("SKILL")
                    listOf(BotSkill.CASUAL, BotSkill.GOOD, BotSkill.EXPERT).forEach { row(it.name, "skill/${it.name}", enabled = it != botSkill) }
                    row("CLASS")
                    table.balance.classes.forEach { row(it.name, "botClass/${it.id}", enabled = it.id != botClass) }
                    row("NEAREST TABLE", "nearest", enabled = !nearest)
                    row("HOST CODE · ${botCode.ifEmpty { "ENTER CODE" }}", "botCode")
                    row(if (tableState.botActive) "RESTART BOT" else "START BOT", "startBot", enabled = nearest || botCode.length == 4)
                }
                val event = table.settings.effective.value.event
                row(if (event.enabled) "EVENT MODE · ON" else "EVENT MODE · OFF", "eventToggle")
                if (event.enabled) row(event.name.ifBlank { "EVENT NAME" }, "eventName")
                row("LEADERBOARD", "leaderboard")
                row("NETWORK PERMISSIONS", "permissions")
                "SYSTEM CONFIGURATION"
            }
            "PRESENCE" -> {
                row("#${service.deviceCode}")
                status.remotePeers.forEach { row(it) }
                "PRESENCE VIEWER"
            }
            "LEADERBOARDS" -> {
                val event = table.settings.effective.value.event.eventName
                emit(leaderboardPage(service.stats?.data?.value ?: StatsRecords(), event, allTime))
                return
            }
            else -> error("Unknown player page $page")
        }
        val snapshot = JSONObject().put("page", page).put("title", title).put("rows", rows).put("device", service.deviceCode)
            .apply {
                if (page == "RAID" && tableState.phase !is TablePhase.Connected) put("join", joinPanel())
                if (page == "HERO") {
                    put("heroName", draft.name)
                    put("nameHint", (if (triedSave) PlayerNames.problem(draft.name) else null) ?: "Up to ${PlayerNames.MAX_LENGTH} letters. Everyone at the table sees it.")
                    put("face", Portraits.name(draft.portraitId))
                    put("canDelete", roster.state.value.characters.size > 1 && roster.state.value.characters.any { it.id == draft.id })
                }
            }.toString()
        emit(snapshot)
    }

    private fun emit(snapshot: String) {
        if (last != snapshot) {
            last = snapshot
            CocosReplayBridge.publishPage(snapshot)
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
