package com.ditto.runeraid.cocos

import com.ditto.runeraid.bot.BotGesture
import com.ditto.runeraid.net.*
import com.ditto.runeraid.rules.*
import com.ditto.runeraid.stats.RunLabel
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** A presentation snapshot. Commands are scoped to the current table, room, and phase. */
internal object CocosRaidScreen {
    // Use the live hand's frame metrics, cost gem and targeting tag in the offline exercise too.
    fun practice(balance: Balance, screen: JSONObject): JSONObject {
        if (!screen.has("fight")) return screen
        val rows = screen.getJSONArray("rows")
        val hand = rows.getJSONArray(rows.length() - 3)
        for (index in 0 until hand.length()) {
            val item = hand.getJSONObject(index)
            val c = requireNotNull(balance.cardByWireId(item.getInt("wireId")))
            val style = CocosArenaAssets.frameStyle(c.element)
            if (!item.has("summary")) item.put("summary", CardText.summary(c, balance.heal))
            item.put("cost", c.cost)
                .put("image", CocosArenaAssets.card(c.id)).put("cardFrame", CocosArenaAssets.frame(c.element))
                .put("borders", JSONArray(listOf(style.left, style.right, style.top, style.bottom)))
                .put("banner", style.banner.toInt(16)).put("tag", CardKind.tag(c.element?.name?.lowercase(), c.target.fightTarget, arena = screen.getJSONObject("fight").optBoolean("arena")))
        }
        return screen
    }

    /**
     * How long a pop is sent: RaidPage draws a hit for under 1 s (`RaidPage::showHit` drops one aged 1 s or more), so
     * 1.2 s covers it with a frame or two to spare and an older pop is never drawn anyway.
     */
    private const val POP_SHOW_MS = 1200L

    /**
     * How long a sound is sent: as long as the state keeps it ([RaidStateMerger.POP_LIFETIME_MS], 2 s). A sound is played
     * once by id, not drawn over time, so it may arrive late (a slow frame, the page rebuilt) and still be the right
     * moment to play; past 2 s it is dropped rather than heard out of place.
     */
    private const val SOUND_SEND_MS = RaidStateMerger.POP_LIFETIME_MS

    fun phase(s: TableUiState) = when {
        s.results != null -> "end"
        s.roomResults != null -> "results"
        s.inRaid -> "fight"
        else -> "lobby"
    }

    fun context(s: TableUiState) = "raid/${s.code}/${s.roomIndex ?: s.roomResults?.roomIndex ?: -1}/${phase(s)}/"

    private fun cell(text: String, detail: String = "", action: String = "", image: String = "",
                     enabled: Boolean = true, picked: Boolean = false, meter: Float = -1f, frame: String = "") =
        JSONObject().put("text", text).put("detail", detail).put("action", action).put("image", image)
            .put("enabled", enabled).put("picked", picked).put("meter", meter.toDouble()).put("frame", frame)

    fun build(state: TableUiState, peer: HubPeer?, balance: Balance, selected: String?, now: Long,
              reduced: Boolean, claimRow: StatsModels.CodeRow? = null, watching: Boolean = false, dropHint: String? = null,
              stillMonsterArt: Boolean = false): String {
        val groups = JSONArray()
        fun row(id: String, style: String, heading: String, side: Int, cells: List<JSONObject>) {
            if (cells.isNotEmpty()) groups.put(JSONObject().put("id", id).put("style", style)
                .put("heading", heading).put("side", side).put("cells", JSONArray(cells)))
        }
        fun line(id: String, text: String, detail: String = "", side: Int = 0) =
            row(id, "line", "", side, listOf(cell(text, detail)))
        val s = state
        val raid = s.raid
        val stage = phase(s)
        val heroes = raid?.heroes.orEmpty().sortedBy { it.slot }
        fun name(h: HeroView?) = PlayerLabel.name(h?.name, h?.let { TableProtocol.className(balance, it.classId) })
        fun seat(slot: Int) = heroes.find { it.slot == slot }
        val selectedCard = selected?.removePrefix("card/")?.toIntOrNull()?.let(balance::cardByWireId)
        val potionHeld = selected?.startsWith("potion/") == true
        val chargeTarget = raid?.telegraph?.takeIf { balance.ability(it.ability)?.kind == AbilityKind.CHARGE }?.abilityTarget
        fun heroTile(h: HeroView, seated: Boolean): JSONObject {
            val health = if (h.away) "AWAY" else when (h.life) {
                HeroLife.UP -> "${h.hp}/${h.maxHp} HP" +
                    (if (h.regenTicks > 0) " +×${h.regenTicks}" else "") +
                    (if (h.ward > 0) " W${h.ward}" else "")
                HeroLife.UNCONSCIOUS -> "REVIVE · ${roomClockSeconds(h.downMs)} s"
                HeroLife.DEAD -> "DEAD"
            }
            val you = h.slot == s.mySlot
            val note = if (seated) listOf(TableProtocol.className(balance, h.classId),
                if (h.bot) "BOT" else h.vote?.name ?: "NO VOTE").joinToString(" · ") else health
            return cell(name(h), note, if (seated) "" else "hero/${h.slot}", CocosArenaAssets.portrait(h.portraitId),
                picked = you, meter = if (seated) -1f else h.hpFraction).apply {
                if (!seated) {
                    val targeted = !h.down && h.slot == chargeTarget
                    if (you) put("youTitle", if (h.name.isBlank()) "YOU" else "YOU · ${h.name.uppercase()}")
                    put("className", TableProtocol.className(balance, h.classId)).put("down", h.down)
                    put("slot", h.slot).put("bot", h.bot).put("shield", h.shielded)
                    put("guarded", h.guarded).put("taunt", h.taunting).put("targeted", targeted)
                    put("armed", if (you) FightArm.you(potionHeld, selectedCard?.target?.fightTarget)
                        else FightArm.party(potionHeld, selectedCard?.target?.fightTarget))
                    put("accessibility", listOfNotNull(note, "Bot".takeIf { h.bot }, "Shield".takeIf { h.shielded },
                        "Guarded".takeIf { h.guarded }, "Taunt".takeIf { h.taunting }, "Targeted".takeIf { targeted })
                        .joinToString(", "))
                }
            }
        }
        val title: String
        var subtitle = ""
        var hud: JSONObject? = null
        val result = s.results
        val board = s.roomResults
        val showBoard = board != null && (result == null || result.victory && board.lastRoom)
        if (stage == "lobby") {
            title = "LOBBY · TABLE ${s.code}"
            subtitle = s.tableEventText.orEmpty()
            line("wait", "Waiting for the host to start")
            if (s.specialRun == RaidRoom.DITTO_OFFICE) line("office", "DITTO OFFICE", "It takes a team to beat the CEO.")
            row("heroes", "heroes", "ADVENTURERS · ${heroes.size}", 0, heroes.map { heroTile(it, true) })
            val levels = Difficulty.entries.map { d ->
                val n = heroes.count { it.vote == d }
                val secs = (balance.raid.reviveWindowMs[d] ?: 0) / 1000
                cell(d.name, "$secs s to revive\n$n vote${if (n == 1) "" else "s"}", "vote/${d.name}",
                    enabled = !s.difficultySetByHost, picked = (if (s.difficultySetByHost) s.difficulty else s.me?.vote) == d)
            }
            row("difficulty", "choices", if (s.difficultySetByHost) "DIFFICULTY · SET BY HOST" else "DIFFICULTY · VOTE", 0, levels)
            val difficulty = s.difficulty?.name ?: "NORMAL"
            line("voteHelp", when {
                s.specialRun == RaidRoom.DITTO_OFFICE -> "Ditto Office has its own numbers; the difficulty counts from the run after."
                s.difficultySetByHost -> "The host set this raid to $difficulty; votes don't count."
                else -> "The raid will be $difficulty. Most votes wins; a tie goes to the easier."
            })
            val connected = peer?.openTopics?.contains(StreamTopic.CTRL) == true
            row("ping", "connection", "YOUR CONNECTION TO THE HOST", 1, listOf(cell(peer?.rttMs?.let { "$it ms" } ?: "— ms",
                listOf(peer?.let { describeLinks(it.transports) } ?: "connecting…", if (connected) "connected" else "reconnecting…").joinToString(" · "))))
            val history = peer?.rttHistory.orEmpty()
            val recent = history.takeLast(20)
            val jitter = if (recent.size < 3) null else recent.zipWithNext { a,b -> abs(a-b) }.sum() / (recent.size-1)
            fun ms(value: Int?) = value?.let { "$it ms" } ?: "—"
            row("metrics", "metrics", "", 1, listOf(cell(ms(peer?.rttMedianMs), "MEDIAN"), cell(ms(history.maxOrNull()), "WORST"),
                cell(ms(jitter), "JITTER"), cell(peer?.let { ((it.receivedPerSec[StreamTopic.CTRL] ?: 0) + (it.receivedPerSec[StreamTopic.LIVE] ?: 0)).toString() } ?: "—", "MSG/S")))
        } else if (stage == "fight") {
            val room = "ROOM ${(s.roomIndex ?: 0) + 1}${if (s.roomCount > 0) "/${s.roomCount}" else ""}"
            val kind = when (s.roomKind) { "boss" -> "BOSS · $room"; "normal" -> room; else -> "$room · ${s.roomKind.uppercase()}" }
            title = listOfNotNull(kind, RunLabel.header(s.specialRun, s.difficulty?.name)).joinToString(" · ")
            hud = JSONObject().put("kind", s.roomKind).put("score", "SCORE ${NumberText.grouped(raid?.score ?: 0)}")
                .put("ping", peer?.let { host -> host.rttMs?.let { "$it ms" } ?: "—" }.orEmpty())
                .put("bot", s.bot?.skill?.name?.lowercase().orEmpty())
                .put("enraged", raid?.enraged == true && !raid.cleared).put("cleared", raid?.cleared == true)
                .put("roomMs", raid?.takeIf { it.monsters.isNotEmpty() }?.roomMsLeft ?: 0)
            val monsters = raid?.monsters.orEmpty()
            row("message", "message", "", 1, CocosRaidMessage.rows(s, balance, selected, dropHint) { name(seat(it)) })
            row("monsters", "monsters", "", 0, monsters.map { m ->
                val def = balance.monsters.find { it.wireId == m.wireId }
                val art = def?.art?.let { id -> balance.monsters.find { it.id == id }?.wireId } ?: m.wireId
                val status = if (!m.alive) "DEFEATED" else listOfNotNull(
                    m.glow?.let { "WEAK: ${it.name}" },
                    if (m.frozen) (if (s.me?.classId == "warrior") "FROZEN · SHATTER IT" else "FROZEN") else null,
                    "POISON · FIRE = FLARE".takeIf { m.poisoned }, "MARKED +50%".takeIf { m.marked }, m.setups.takeIf { it.isNotEmpty() }
                ).joinToString(" · ")
                val statusElement = when {
                    !m.alive -> null
                    m.frozen -> Element.ICE
                    m.marked -> Element.HOLY
                    m.poisoned -> Element.POISON
                    else -> m.glow
                }
                cell((def?.name ?: "Monster").uppercase(), status, "monster/${m.index}",
                    "monsters/monster_$art.png", m.alive, meter = m.hpPercent / 100f)
                    .put("boss", m.boss).put("glow", m.glow?.name.orEmpty()).put("index", m.index).put("statusElement", statusElement?.name.orEmpty())
                    .put("armed", m.alive && selectedCard?.isAttack == true && !selectedCard.targetsAll)
                    .put("accessibility", listOfNotNull("Boss".takeIf { m.boss }, "${m.hpPercent}%",
                        status.takeIf { it.isNotEmpty() }).joinToString(", "))
                    .put("artId", art).put("separateHitNumbers", def?.id == "adam_fish").put("ability", if (m.alive) m.ability else 0)
                    .put("left", m.abilityMs).put("windup", m.abilityWindupMs).put("frozen", m.frozen)
            })
            row("party", "party", "", 1, s.teammates.map { heroTile(it, false) })
            if (s.me?.life == HeroLife.DEAD) {
                if (!watching) {
                    row("dead", "death", "", 1, listOf(cell("YOU DIED",
                        "Nobody saved you in time. Watch the rest of the raid, or leave.")))
                    row("deathActions", "button", "", 1, listOf(cell("WATCH", action = "watch"),
                        cell("LEAVE", action = "leave")))
                }
            } else {
                row("hand", "cards", "", 1, raid?.hand.orEmpty().mapNotNull(balance::cardByWireId).map { c ->
                    val style = CocosArenaAssets.frameStyle(c.element)
                    val hint = when {
                        raid?.frozen == true && c.element == Element.PHYSICAL && c.isAttack -> Element.ICE
                        c.element != null && monsters.any { it.alive && it.glow == c.element } -> c.element
                        else -> null
                    }
                    cell(c.name, CardText.summary(c, balance.heal), "card/${c.wireId}", CocosArenaAssets.card(c.id),
                        s.me?.down == false, selected == "card/${c.wireId}", frame = CocosArenaAssets.frame(c.element)).put("cost", c.cost)
                        .put("hintColor", hint?.let { CocosArenaAssets.elementColor(it).toInt(16) })
                        .put("borders", JSONArray(listOf(style.left, style.right, style.top, style.bottom)))
                        .put("banner", style.banner.toInt(16)).put("tag", CardKind.tag(c.element?.name?.lowercase(), c.target.fightTarget))
                })
            }
            if (raid != null && s.me?.life != HeroLife.DEAD) {
                row("belt", "belt", "BELT", 1, List(balance.raid.beltSlots) { slot ->
                    val wire = raid.belt.getOrNull(slot)
                    if (wire == null) cell("Empty belt slot", enabled = false)
                    else {
                        val action = "potion/$wire/$slot"
                        cell(balance.loot.find { it.wireId == wire }?.name ?: "Potion", action = action,
                            enabled = s.me?.down == false, picked = selected == action).put("potion", wire)
                    }
                })
            }
            s.me?.let { hero ->
                val power = raid?.powerTenths ?: 0
                val resource = balance.classes.find { it.id == hero.classId }?.powerName ?: "Power"
                row("you", "party", "", 1, listOf(heroTile(hero, false).put("power", power)
                    .put("resource", resource.uppercase()).put("powerMax", balance.power.max).put("powerLabel", "${resource.uppercase()} ${power / 10}/${balance.power.max}")
                    .put("powerColor", CocosArenaAssets.powerColor(hero.classId).toInt(16))))
            }
        } else {
            title = result?.title ?: board?.title.orEmpty().uppercase()
            if (showBoard) {
                subtitle = if (board.lastRoom) "+${NumberText.grouped(board.roomPoints)} BOSS ROOM · FINAL SCORE ${NumberText.grouped(board.score)}"
                    else "+${NumberText.grouped(board.roomPoints)} POINTS · SCORE ${NumberText.grouped(board.score)}"
                if (board.lastRoom) row("victory", "victory", "", 0, listOf(cell("VICTORY")))
                row("boardTitle", "boardTitle", "", 0, listOf(cell(board.title.uppercase(), subtitle)))
                val stats = board.rows.map(board::stats)
                val columns = listOf(stats.map { it.damage }, stats.map { it.healing }, stats.map { it.saves })
                val stars = columns.map(ResultsRanking::stars)
                if (board.lastRoom) line("whole", "WHOLE RUN")
                fun scoreRow(id: String, cells: List<JSONObject>) = row(id, "scoreRow", "", 0, cells)
                val labels = listOf("HERO", "DAMAGE", "HEALING", "SAVES") + if (board.lastRoom) emptyList() else listOf("")
                scoreRow("stats", labels.map { cell(it) })
                board.rows.forEachIndexed { i, r ->
                    val hero = seat(r.slot)
                    val identity = cell(name(hero), image = hero?.let { CocosArenaAssets.portrait(it.portraitId) }.orEmpty())
                        .put("slot", r.slot).put("mine", r.slot == s.mySlot)
                    val statsCells = columns.mapIndexed { j, col -> cell(NumberText.grouped(col[i]), picked = stars[j][i]) }
                    val ready = if (board.lastRoom) emptyList() else listOf(cell(when {
                        r.away -> "AWAY"
                        r.continued -> ""
                        else -> "…"
                    }).put("continued", r.continued && !r.away))
                    scoreRow("seat${r.slot}", listOf(identity) + statsCells + ready)
                }
                val idx = board.rows.indexOfFirst { it.slot == s.mySlot }
                val rank = ResultsRanking.rankLine(columns[0], columns[1], columns[2], idx)
                if (!board.lastRoom && board.kind == "treasure") {
                    val full = TreasureLabel.full(raid?.belt?.size ?: 0, balance.raid.beltSlots)
                    val loot = raid?.treasure.orEmpty().map { item ->
                        val h = item.takenBySlot?.let(::seat)
                        val taker = TreasureLabel.taker(item.claimed, item.takenBySlot, s.mySlot, h?.name, h?.classId)
                        cell(taker ?: if (full) "FULL" else item.name, action = "loot/${item.lootId}",
                            enabled = !item.claimed && !full && s.me?.down == false)
                    }
                    row("loot", "choices", "TREASURE · ${TreasureLabel.header(raid?.belt?.size ?: 0, balance.raid.beltSlots)}", 1,
                        loot.ifEmpty { listOf(cell(TreasureLabel.emptyLine(raid != null))) })
                }
                line("summary", "${if (board.lastRoom) "RUN" else "ROOM"} TIME ${roomClockText(if (board.lastRoom) board.runMs else board.roomMs)} · COMBOS ${if (board.lastRoom) board.runCombos else board.combos}", rank.orEmpty(), 1)
                if (!board.lastRoom) row("continue", "button", "${board.ready}/${board.needed} READY · ${board.secondsLeft(now)} s", 1,
                    listOf(cell(if (s.continueWaiting) "WAITING FOR OTHERS… ${board.ready}/${board.needed}" else "CONTINUE", action = "continue/${board.roomIndex}", enabled = s.canContinue)))
            } else if (result != null) {
                row("outcome", "outcome", "", 0, listOf(cell(result.title)
                    .put("defeat", result.defeat).put("victory", result.victory)))
                if (result.victory) line("bossDefeated", "The boss is defeated!")
                val total = if (result.roomCount > 0) "/${result.roomCount}" else ""
                line("roomsCleared", "Rooms cleared: ${result.roomsCleared}$total")
                line("score", "Score: ${NumberText.grouped(result.score)}")
            }
            if (result != null) {
                s.runClaim?.let { claim ->
                    if (claimRow?.claim == claim && claimRow.showCode) {
                        row("code", "prize", "", 1, listOf(cell("SAVE THIS CODE TO CLAIM A PRIZE", claim.code)
                            .put("qr", PrizeQr.rows(claim.code))))
                        line("saveHint", "Take a screenshot. Whoever shows this code at a host claims the prize.", side = 1)
                        if (!claimRow.status.ranked) line("unranked", "Bots played, so this one isn't on the leaderboard.", side = 1)
                        val marks = claimRow.status.claim.claims
                        if (marks.isNotEmpty()) {
                            val detail = marks.joinToString(", ") { "host #${it.hostCode} at ${StatsModels.whenText(it.claimedAtMs)}" }
                            line("redeemed", if (marks.size > 1) "CLAIMED TWICE" else "CLAIMED", detail, 1)
                        }
                    } else {
                        line("code", "SAVING YOUR PRIZE CODE…", "It shows here once the host's record of this run reaches your phone.", 1)
                    }
                }
                line("next", "Waiting for the host to start the next raid…", side = if (showBoard) 1 else 0)
                row("leave", "button", "", if (showBoard) 1 else 0, listOf(cell("LEAVE", action = "leave")))
            }
        }
        val gestures = JSONArray()
        if (s.botActive) for (g in s.botGestures) {
            if (g.releaseMs + 260 < now) continue
            val source = when (g.kind) {
                BotGesture.Kind.CARD -> "card/${g.wireId}"
                BotGesture.Kind.POTION -> "potion/${g.wireId}/"
                BotGesture.Kind.LOOT -> "loot/${g.wireId}"
                BotGesture.Kind.CATCH -> "catch/${g.wireId}"
                BotGesture.Kind.INTERRUPT -> "interrupt/${g.targetMonster}"
                BotGesture.Kind.CONTINUE_ROOM -> "continue/${g.wireId}"
            }
            val drag = g.kind == BotGesture.Kind.CARD || g.kind == BotGesture.Kind.POTION
            val target = if (drag) g.targetMonster?.let { "monster/$it" } ?: g.targetHero?.let { "hero/$it" } else null
            gestures.put(JSONObject().put("source", source).put("target", target.orEmpty())
                .put("drag", drag).put("start", g.startMs).put("press", g.pressMs)
                .put("release", g.releaseMs).put("seed", g.wobbleSeed).put("hit", g.hit))
        }
        val pops = JSONArray()
        if (stage == "fight") for (pop in s.pops) {
            if (now - pop.atMs !in 0L..POP_SHOW_MS) continue
            val action = when (val t = pop.target) {
                is PopTarget.Hero -> "hero/${t.slot}"
                is PopTarget.Monster -> "monster/${t.index}"
            }
            pops.put(JSONObject().put("id", pop.id).put("target", action).put("text", pop.text)
                .put("kind", pop.kind.name).put("at", pop.atMs).put("source", pop.source))
        }
        // My hero's Raid moments (every stage, so a room's clear or the run's end plays too); Cocos plays each id once.
        // Only the last SOUND_SEND_MS: the state prunes them only when a new one comes.
        val sounds = JSONArray()
        for (sound in s.sounds) if (now - sound.atMs in 0L..SOUND_SEND_MS) sounds.put(JSONObject().put("id", sound.id).put("kind", sound.kind)
            .put("element", sound.element).put("weakness", sound.weakness))
        val pending = s.pendingCatch
        if (pending != null && stage != "fight" && s.results == null) row("catch", "button", "HEAL FROM ${name(seat(pending.fromSlot)).uppercase()}", 1,
            listOf(cell("TAP OR SWIPE UP", action = "catch/${pending.catchId}")))
        return JSONObject().put("page", "RAID_TABLE").put("phase", stage).put("wing", s.roomWing).put("context", context(s))
            .put("title", title).put("subtitle", subtitle).put("hud", hud).put("reduced", reduced)
            .put("stillMonsterArt", stillMonsterArt).put("scoreboard", showBoard).put("finalBoard", board?.lastRoom == true)
            .put("observed", raid?.receivedAtMs ?: 0)
            .put("powerTenths", raid?.powerTenths ?: 0).put("powerMax", balance.power.max)
            .put("powerRefill", if (s.betweenRooms) 0 else balance.power.refillPerSecond)
            .put("backdrop", if (stage == "fight" && s.roomWing.isNotEmpty()) RoomBackdrop.assetPath(s.roomWing) else "")
            .put("history", JSONArray(if (stage == "lobby") peer?.rttHistory.orEmpty() else emptyList()))
            .put("catchAt", pending?.receivedAtMs ?: 0).put("catchMs", pending?.windowMs ?: 0)
            .put("gestures", gestures).put("pops", pops).put("sounds", sounds).put("groups", groups).toString()
    }
}
