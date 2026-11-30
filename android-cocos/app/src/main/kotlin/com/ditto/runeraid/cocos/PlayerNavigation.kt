package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.ArenaClient
import com.ditto.runeraid.net.ArenaOffline
import com.ditto.runeraid.net.ArenaPhase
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
import com.ditto.runeraid.stats.Leaderboard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private var page = "MENU"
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
                    CocosReplayBridge.setKeepScreenOn(place != PlayerMetadata.Place.MENU)
                }
            }
            launch { roster.state.collect { publish() } }
            launch { table.state.collect { if (page == "RAID") publish() } }
            launch { arena.state.collect { if (page == "ARENA" && it.phase == ArenaPhase.Lobby) publish() } }
            launch { table.settings.effective.collect { if (page == "SETTINGS" || page == "LEADERBOARDS") publish() } }
            launch { service.status.collectLatest {
                publish()
                service.stats?.data?.collect { if (page == "LEADERBOARDS") publish() }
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
        page = if (page == "HERO") lobby else "MENU"
        publish()
        return true
    }

    fun action(id: String) {
        when {
            id == "back" -> back()
            page == "MENU" -> {
                val item = MainMenu.Item.entries.firstOrNull { it.name == id && it.opens } ?: return
                page = item.name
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
            is TablePhase.Connected -> if (connected && host != null)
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
        val rows = JSONArray()
        fun row(text: String, id: String = "", asset: String = "", enabled: Boolean = true) {
            rows.put(JSONObject().put("text", text).put("action", id).put("asset", asset).put("enabled", enabled))
        }
        val selected = roster.state.value.selected
        val tableState = table.state.value
        val status = service.status.value
        val title = when (page) {
            "MENU" -> {
                MainMenu.Item.entries.forEach { row(it.title, it.name, "icons/${it.icon}.png") }
                ""
            }
            "RAID" -> {
                if (tableState.phase is TablePhase.Connected) {
                    row("LOBBY · TABLE ${tableState.code}")
                    tableState.tableEventText?.let { row(it) }
                    tableState.raid?.heroes?.sortedBy { it.slot }?.forEach { hero ->
                        row(table.playerName(hero.slot))
                    }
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
                row("NETWORK PERMISSIONS", "permissions")
                "SYSTEM CONFIGURATION"
            }
            "PRESENCE" -> {
                row("#${service.deviceCode}")
                status.remotePeers.forEach { row(it) }
                "PRESENCE VIEWER"
            }
            "LEADERBOARDS" -> {
                val records = service.stats?.data?.value ?: StatsRecords()
                val board = Leaderboard.build(records.runs, records.arena, table.settings.effective.value.event.eventName)
                board.teams.forEach { team ->
                    row(team.difficulty.uppercase())
                    team.teams.forEach { row("${it.rank}. ${it.names.joinToString()} · ${it.score}") }
                }
                row("TOP DAMAGE")
                board.damage.forEach { row("${it.rank}. ${it.name} · ${it.value}") }
                row("TOP HEALING")
                board.healing.forEach { row("${it.rank}. ${it.name} · ${it.value}") }
                row("ARENA WINS")
                board.arena.forEach { row("${it.rank}. ${it.name} · ${it.wins}") }
                "LEADERBOARDS"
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
        if (last != snapshot) {
            last = snapshot
            CocosReplayBridge.publishPage(snapshot)
        }
    }
}
