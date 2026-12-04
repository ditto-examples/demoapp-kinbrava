package com.ditto.runeraid.cocos

import android.app.UiAutomation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.PixelCopy
import android.view.Surface
import androidx.test.platform.app.InstrumentationRegistry
import com.ditto.runeraid.bot.BotGesture
import com.ditto.runeraid.bot.BotSkill
import com.ditto.runeraid.net.BotSettings
import com.ditto.runeraid.net.PendingCatch
import com.ditto.runeraid.net.ClaimHashes
import com.ditto.runeraid.net.HeroView
import com.ditto.runeraid.net.HubPeer
import com.ditto.runeraid.net.LootView
import com.ditto.runeraid.net.MonsterView
import com.ditto.runeraid.net.RaidResults
import com.ditto.runeraid.net.RaidView
import com.ditto.runeraid.net.RoomResultsBoard
import com.ditto.runeraid.net.StatsModels
import com.ditto.runeraid.net.StatsRecords
import com.ditto.runeraid.net.StreamTopic
import com.ditto.runeraid.net.TableEvent
import com.ditto.runeraid.net.TablePhase
import com.ditto.runeraid.net.TableUiState
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.Difficulty
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.rules.HeroLife
import com.ditto.runeraid.stats.ArenaRecord
import com.ditto.runeraid.stats.ArenaSide
import com.ditto.runeraid.rules.ArenaResult
import com.ditto.runeraid.stats.ClaimRecord
import com.ditto.runeraid.stats.RecordKind
import com.ditto.runeraid.stats.ClaimCode
import com.ditto.runeraid.stats.LocalClaim
import com.ditto.runeraid.stats.RunOutcome
import com.ditto.runeraid.stats.RunPlayerRow
import com.ditto.runeraid.stats.RunRecord
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Exercises the Cocos render path with local table snapshots and no dependency on a live Ditto connection. */
class RaidScreenDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Test
    fun messagePriorityPreservesTheCatchAndReportsADeadOrDownedPlayer() {
        val fight = states().first { it.first == "fight" }.second
        val raid = requireNotNull(fight.raid)
        val dead = states().first { it.first == "dead" }.second
        val heal = PendingCatch(24, 1, 1600, raid.receivedAtMs)
        fun messages(s: TableUiState) = CocosRaidMessage.rows(s, Balance.default, null) { "Mira" }
        fun kinds(s: TableUiState) = messages(s).map { it.getString("kind") }

        val simultaneous = dead.copy(pendingCatch = heal)
        assertEquals(listOf("warning", "catch"), kinds(simultaneous))
        assertEquals("", messages(simultaneous).first().getString("action"))
        assertEquals("catch/24", messages(simultaneous).last().getString("action"))
        assertEquals(listOf("warning", "other"), kinds(dead))
        assertEquals("YOU DIED · YOUR PARTY FIGHTS ON", messages(dead).last().getString("text"))

        val quiet = raid.copy(monsters = raid.monsters.map { it.copy(ability = 0) })
        val down = fight.copy(raid = quiet.copy(heroes = quiet.heroes.map {
            if (it.slot == fight.mySlot) it.copy(life = HeroLife.UNCONSCIOUS, downMs = 1100) else it
        }))
        assertEquals(listOf("catch", "other"), kinds(down.copy(pendingCatch = heal)))
        assertTrue(messages(down).single().getString("text").contains("2 S FOR A TEAMMATE"))
        assertEquals(listOf("idle"), kinds(fight.copy(raid = quiet)))
        assertTrue(messages(fight.copy(interruptPending = true)).first().getBoolean("used"))
    }

    @Test
    fun rendersRaidPhasesInBothOrientations() {
        val context = instrumentation.targetContext
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        val automation = instrumentation.uiAutomation
        val resolver = context.contentResolver
        val previousRotation = Settings.System.getInt(resolver, Settings.System.USER_ROTATION, Surface.ROTATION_0)
        val rotationWasAutomatic = Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val rotation = activity.windowManager.defaultDisplay.rotation
        val quarterTurn = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
        val portraitNow = activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val naturalPortrait = portraitNow != quarterTurn
        val captureDir = File(context.getExternalFilesDir(null), "raid-screen-test").apply { mkdirs() }
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            for (portrait in listOf(true, false)) {
                val desiredRotation = if (portrait == naturalPortrait) Surface.ROTATION_0 else Surface.ROTATION_90
                assertTrue("Unable to rotate display", automation.setRotation(desiredRotation))
                val orientation = if (portrait) "portrait" else "landscape"
                var footerBottom: Int? = null
                var previous = frame(activity, portrait)
                for ((screen, state) in states()) {
                    val phase = when (screen) {
                        "saving", "defeat" -> "end"
                        "dead", "watching" -> "fight"
                        else -> screen
                    }
                    val json = CocosRaidScreen.build(state, host, Balance.default, null, state.raid!!.receivedAtMs,
                        reduced = true, claimRow = state.runClaim?.let { prizeStatus(it, screen == "end") },
                        watching = screen == "watching")
                    val page = JSONObject(json)
                    assertEquals("RAID_TABLE", page.getString("page"))
                    assertEquals(phase, page.getString("phase"))
                    val rows = page.getJSONArray("groups")
                    val groups = (0 until rows.length()).map(rows::getJSONObject).associateBy { it.getString("id") }
                    val required = when (screen) {
                        "dead" -> listOf("monsters", "dead", "deathActions", "you")
                        "watching" -> listOf("monsters", "you")
                        "defeat" -> listOf("outcome", "roomsCleared", "score", "leave")
                        "lobby" -> listOf("heroes", "difficulty", "ping")
                        "fight" -> listOf("monsters", "party", "hand", "belt", "you", "message")
                        "results" -> listOf("stats", "loot", "continue")
                        else -> listOf("whole", "stats", "code")
                    }
                    assertTrue("$phase is missing ${required - groups.keys}", groups.keys.containsAll(required))
                    fun cells(group: String): List<JSONObject> {
                        val values = groups.getValue(group).getJSONArray("cells")
                        return (0 until values.length()).map(values::getJSONObject)
                    }
                    when (screen) {
                        "dead", "watching" -> {
                            assertTrue("hand" !in groups && "belt" !in groups)
                            if (screen == "dead")
                                assertEquals(listOf("watch", "leave"), cells("deathActions").map { it.getString("action") })
                            else assertTrue("deathActions" !in groups && "dead" !in groups)
                        }
                        "defeat" -> {
                            assertTrue(cells("outcome").single().getBoolean("defeat"))
                            assertEquals("Rooms cleared: 0/3", cells("roomsCleared").single().getString("text"))
                            assertEquals("Score: 1,300", cells("score").single().getString("text"))
                        }
                        "lobby" -> {
                            assertEquals(listOf("Hazel", "Mira"), cells("heroes").map { it.getString("text") })
                            assertEquals("24 ms", cells("ping").single().getString("text"))
                        }
                        "fight" -> {
                            assertEquals(listOf("Cleave", "Shatter Strike", "Flame Brand", "Shield Wall"),
                                cells("hand").map { it.getString("text") })
                            val belt = cells("belt")
                            assertEquals(Balance.default.raid.beltSlots, belt.size)
                            assertEquals("potion/601/0", belt.first().getString("action"))
                            assertTrue(belt.drop(1).all { it.getString("text") == "Empty belt slot" &&
                                it.getString("action").isEmpty() && !it.getBoolean("enabled") })
                            assertEquals("STRIKE", cells("hand").first().getString("tag"))
                            assertEquals("interrupt/0", cells("message").single { it.getString("kind") == "warning" }.getString("action"))
                        }
                        "results" -> {
                            assertEquals("Health Potion", cells("loot").single().getString("text"))
                            assertEquals("continue/1", cells("continue").single().getString("action"))
                        }
                        "saving", "end" -> {
                            assertEquals("VICTORY", page.getString("title").uppercase())
                            val code = state.runClaim!!.code
                            if (screen == "saving") {
                                assertEquals("SAVING YOUR PRIZE CODE…", cells("code").single().getString("text"))
                                assertTrue(!cells("code").single().has("qr"))
                                assertTrue("Unconfirmed prize code is visible", !json.contains(code))
                            } else {
                                assertTrue(json.contains("SAVE THIS CODE TO CLAIM A PRIZE"))
                                assertEquals(code, cells("code").single().getString("detail"))
                                val qr = cells("code").single().getJSONArray("qr")
                                assertTrue("Confirmed prize QR is incomplete", qr.length() >= 21 &&
                                    (0 until qr.length()).all { qr.getString(it).length == qr.length() })
                            }
                        }
                    }
                    instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json) }
                    val current = frame(activity, portrait, previous)
                    File(captureDir, "$screen-$orientation.png").outputStream().use {
                        assertTrue(current.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    val config = activity.resources.configuration
                    if (!portrait && phase == "fight" && config.screenWidthDp >= 600 &&
                        config.screenHeightDp >= 350 && config.fontScale <= 1.05f) {
                        val you = instrumentation.raidControlBounds(cells("you").single().getString("text") + ",")
                        val monster = instrumentation.raidControlBounds(cells("monsters").first().getString("text") + ",")
                        val header = instrumentation.raidControlBounds(page.getString("title"))
                        assertTrue("Room title must be above the monster", header.bottom <= monster.top)
                        assertTrue("Player controls must stay in the right column", you.left > monster.right)
                        assertTrue("Monster and player footer should reach the bottom together", abs(monster.bottom - you.bottom) <= 2)
                        footerBottom?.let { assertEquals("Footer moved on $screen", it, you.bottom) }
                        footerBottom = you.bottom
                        if (screen == "fight") {
                            val card = instrumentation.raidControlBounds("Cleave,")
                            val potion = instrumentation.raidControlBounds("Health Potion")
                            assertTrue("Hand must be above the belt", card.bottom <= potion.top)
                            if (config.screenHeightDp < 520)
                                assertTrue("Short-window belt must be beside You", potion.right < you.left && potion.centerY() in you.top..you.bottom)
                        }
                    }
                    if (screen == "end" && !portrait) {
                        val x = current.width * 3 / 4
                        val start = current.height * 4 / 5
                        val end = start - current.height / 12
                        automation.executeShellCommand("input swipe $x $start $x $end 650").use { descriptor ->
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
                        }
                        val scrolled = frame(activity, portrait)
                        File(captureDir, "end-scrolled-landscape.png").outputStream().use {
                            assertTrue(scrolled.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                        scrolled.recycle()
                    }
                    previous.recycle()
                    previous = current
                }
                previous.recycle()
                if (portrait) {
                    val fight = states().first { it.first == "fight" }.second
                    RaidMonsterMotionCheck(activity, instrumentation, fight, host, File(captureDir, "boss-motion")).verify()
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            automation.setRotation(if (rotationWasAutomatic) UiAutomation.ROTATION_UNFREEZE else previousRotation)
        }
    }

    @Test
    fun victoryStarsStayBesideOneDigitAndGroupedScores() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            val victory = states().first { it.first == "end" }.second
            val page = JSONObject(CocosRaidScreen.build(victory, host, Balance.default, null,
                requireNotNull(victory.raid).receivedAtMs, reduced = true))
            val groups = page.getJSONArray("groups")
            val row = (0 until groups.length()).map(groups::getJSONObject).single { it.getString("id") == "seat0" }
            val values = listOf("1,633", "1,234,567", "2")
            values.forEachIndexed { index, value ->
                row.getJSONArray("cells").getJSONObject(index + 1).put("text", value).put("picked", true)
            }
            page.put("groups", org.json.JSONArray().put(row))
            instrumentation.runOnMainSync {
                CocosReplayBridge.closeNavigation()
                CocosReplayBridge.publishPage(page.toString())
            }
            val surface = activity.glSurfaceView
            val origin = IntArray(2)
            val density = activity.resources.displayMetrics.density
            for (value in values) {
                val cell = instrumentation.raidControlBounds(value) { it == value }
                surface.getLocationOnScreen(origin)
                cell.offset(-origin[0], -origin[1])
                val bitmap = Bitmap.createBitmap(cell.width(), cell.height(), Bitmap.Config.ARGB_8888)
                try {
                    val ready = CountDownLatch(1)
                    var status = PixelCopy.ERROR_UNKNOWN
                    PixelCopy.request(surface, cell, bitmap, { status = it; ready.countDown() }, mainHandler)
                    check(ready.await(2, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS)
                    // Project the gold ink onto the x axis. The first run is the star silhouette.
                    val ink = BooleanArray(bitmap.width) { x ->
                        (bitmap.height / 6 until bitmap.height * 5 / 6).any { y ->
                            val color = bitmap.getPixel(x, y)
                            android.graphics.Color.red(color) > 180 && android.graphics.Color.green(color) > 125 &&
                                android.graphics.Color.blue(color) < 140
                        }
                    }
                    val star = ink.indexOfFirst { it }
                    assertTrue("Missing star beside $value", star >= 0)
                    val end = (star until ink.size).first { !ink[it] }
                    val digit = (end until ink.size).first { ink[it] }
                    val gap = (digit - end) / density
                    assertTrue("Star and $value have a ${gap}dp gap", gap in 2f..7f)
                    assertTrue("Star overlaps the first digit of $value", (end - star) / density <= 13f *
                        activity.resources.configuration.fontScale)
                } finally {
                    bitmap.recycle()
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun combatBadgesTrackTheChargedHeroAndMonsterState() {
        val fight = states().first { it.first == "fight" }.second
        val raid = requireNotNull(fight.raid)
        val boss = raid.monsters.single().copy(boss = true, frozen = true, poisoned = true, marked = true,
            glow = Element.HOLY, ability = 701, abilityTarget = fight.mySlot)
        val me = requireNotNull(fight.me).copy(shielded = true, guarded = true, taunting = true, bot = true)
        fun cells(alive: Boolean): Map<String, JSONObject> {
            val hero = if (alive) me else me.copy(life = HeroLife.UNCONSCIOUS)
            val heroes = raid.heroes.map { if (it.slot == hero.slot) hero else it }
            val state = fight.copy(raid = raid.copy(heroes = heroes, monsters = listOf(boss)))
            val groups = JSONObject(CocosRaidScreen.build(state, host, Balance.default, null,
                raid.receivedAtMs, reduced = false)).getJSONArray("groups")
            return (0 until groups.length()).map(groups::getJSONObject).associate {
                it.getString("id") to it.getJSONArray("cells").getJSONObject(0)
            }
        }
        val active = cells(true)
        val monster = active.getValue("monsters")
        assertTrue(monster.getBoolean("boss"))
        assertEquals("ICE", monster.getString("statusElement"))
        assertEquals("WEAK: HOLY · FROZEN · SHATTER IT · POISON · FIRE = FLARE · MARKED +50%", monster.getString("detail"))
        val you = active.getValue("you")
        for (key in listOf("bot", "shield", "guarded", "taunt", "targeted")) assertTrue(key, you.getBoolean(key))
        assertTrue(!active.getValue("party").getBoolean("targeted"))
        assertTrue(!cells(false).getValue("you").getBoolean("targeted"))
    }

    @Test
    fun officeRecoveryRaisesAGreenPercentageAboveTheBoss() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            // A cold GL surface must present the player before the fixture takes over its scene.
            instrumentation.raidControlBounds("RAID W/HOST")
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val fight = states().first { it.first == "fight" }.second
            val output = File(context.getExternalFilesDir(null), "raid-screen-test/boss-heal")
            RaidMonsterMotionCheck(activity, instrumentation, fight, host, output).verifyRecoveryNumber()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun botCardAndPotionTravelUseTheLiveTargetsAndReleaseClockInStandardGameMode() {
        val fight = states().first { it.first == "fight" }.second
        val now = SystemClock.elapsedRealtime()
        val wire = requireNotNull(fight.raid).hand.first()
        val card = BotGesture(1, BotGesture.Kind.CARD, wire, 0, null, now - 150, now - 80, now + 200, 51)
        val potion = card.copy(id = 2, kind = BotGesture.Kind.POTION, wireId = 42, targetMonster = null, targetHero = 1,
            startMs = now + 500, pressMs = now + 675, releaseMs = now + 900)
        val bot = fight.copy(bot = BotSettings(BotSkill.GOOD, "warrior", "TEST"), botGestures = listOf(card, potion))
        fun gestures(state: TableUiState, at: Long) =
            JSONObject(CocosRaidScreen.build(state, host, Balance.default, null, at, reduced = true))
                .getJSONArray("gestures")
        val active = gestures(bot, now)
        assertEquals(2, active.length())
        val attack = active.getJSONObject(0)
        assertEquals("card/$wire", attack.getString("source"))
        assertEquals("monster/0", attack.getString("target"))
        assertTrue(attack.getBoolean("drag"))
        assertEquals(card.pressMs, attack.getLong("press"))
        assertEquals(card.releaseMs, attack.getLong("release"))
        val heal = active.getJSONObject(1)
        assertEquals("potion/42/", heal.getString("source"))
        assertEquals("hero/1", heal.getString("target"))
        assertEquals(1, gestures(bot, card.releaseMs + 261).length())
        assertEquals(0, gestures(bot.copy(bot = null), now).length())
    }

    @Test
    fun raidCardShadowUpdatesWithMonsterStateAndSelection() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val fight = states().first { it.first == "fight" }.second
            val raid = requireNotNull(fight.raid)
            val base = raid.monsters.single().copy(glow = null, frozen = false)
            val id = Balance.default.card("shatter_strike").wireId
            fun publish(monsters: List<MonsterView>, expectedHint: Int?, selected: Boolean = false) {
                val state = fight.copy(raid = raid.copy(hand = listOf(id), monsters = monsters))
                val page = JSONObject(CocosRaidScreen.build(state, host, Balance.default,
                    if (selected) "card/$id" else null, raid.receivedAtMs, reduced = true))
                val groups = page.getJSONArray("groups")
                val hand = (0 until groups.length()).map(groups::getJSONObject).single { it.getString("id") == "hand" }
                val card = hand.getJSONArray("cells").getJSONObject(0)
                assertEquals(expectedHint, if (card.has("hintColor")) card.getInt("hintColor") else null)
                // No other nearby card or telegraph can paint the sampled background.
                page.put("groups", org.json.JSONArray().put(hand))
                instrumentation.runOnMainSync { CocosReplayBridge.publishPage(page.toString()) }
            }
            fun edge(): IntArray {
                val surface = activity.glSurfaceView
                val rect = instrumentation.raidControlBounds("Shatter Strike,")
                val origin = IntArray(2)
                surface.getLocationOnScreen(origin)
                rect.offset(-origin[0], -origin[1])
                val x = rect.right + (2 * activity.resources.displayMetrics.density).toInt()
                rect.set(x, rect.centerY() - 8, x + 2, rect.centerY() + 8)
                val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                val ready = CountDownLatch(1)
                var status = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(surface, rect, bitmap, { status = it; ready.countDown() }, mainHandler)
                check(ready.await(2, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS)
                val rgb = bitmap.getPixel(0, 0)
                bitmap.recycle()
                return intArrayOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255)
            }
            fun awaitEdge(label: String, matches: (IntArray) -> Boolean) {
                val end = SystemClock.elapsedRealtime() + 3_000
                do {
                    val rgb = edge()
                    if (matches(rgb)) return
                    SystemClock.sleep(45)
                } while (SystemClock.elapsedRealtime() < end)
                error("$label shadow at the card edge: ${edge().contentToString()}")
            }
            publish(listOf(base), null)
            val neutral = edge()
            val weak = base.copy(index = 1, glow = Element.PHYSICAL)
            publish(listOf(base, weak), 0xCCC7BD)
            awaitEdge("physical") { it[0] > neutral[0] + 12 && abs(it[0] - it[2]) < 24 }
            publish(listOf(base.copy(frozen = true), weak), 0x73C7FF)
            awaitEdge("shatter") { rgb ->
                val red = rgb[0] - neutral[0]
                rgb[2] - neutral[2] > red + 10 && rgb[1] - neutral[1] > red + 6
            }
            publish(listOf(base.copy(frozen = true), weak), 0x73C7FF, selected = true)
            awaitEdge("selected") { it[0] > it[2] + 28 && it[1] > it[2] + 12 }
            publish(listOf(base, weak.copy(hpPercent = 0)), null)
            awaitEdge("cleared") { rgb -> rgb.indices.all { abs(rgb[it] - neutral[it]) <= 3 } }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun lowPowerDimsTheWholeCardAndRefillRestoresItBetweenSnapshots() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val fight = states().first { it.first == "fight" }.second
            // Isolate face saturation. A matching weakness casts its own colored shadow
            // through a translucent card and is measured separately in the shadow test.
            val snapshot = requireNotNull(fight.raid)
            val raid = snapshot.copy(monsters = snapshot.monsters.map { it.copy(glow = null, frozen = false) })
            fun publish(tenths: Int, held: Boolean) {
                val now = SystemClock.elapsedRealtime()
                val state = fight.copy(raid = raid.copy(powerTenths = tenths, receivedAtMs = now), betweenRooms = held)
                val json = CocosRaidScreen.build(state, host, Balance.default, null, now, reduced = true)
                instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json) }
            }
            fun chroma(low: Boolean): Double {
                val surface = activity.glSurfaceView
                val region = instrumentation.raidControlBounds("Flame Brand,") { ("not enough power" in it) == low }
                val origin = IntArray(2)
                surface.getLocationOnScreen(origin)
                region.offset(-origin[0], -origin[1])
                check(region.intersect(0, 0, surface.width, surface.height))
                val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                val ready = CountDownLatch(1)
                var status = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(surface, region, bitmap, { status = it; ready.countDown() }, mainHandler)
                check(ready.await(2, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS)
                val pixels = IntArray(96 * 96)
                bitmap.getPixels(pixels, 0, 96, 0, 0, 96, 96)
                bitmap.recycle()
                return pixels.map {
                    val r = (it shr 16) and 255
                    val g = (it shr 8) and 255
                    val b = it and 255
                    maxOf(r, g, b) - minOf(r, g, b)
                }.average()
            }
            publish(100, held = true)
            val full = chroma(low = false)
            publish(20, held = true)
            instrumentation.raidControlBounds("Cleave,") { "not enough power" !in it }
            val dimmed = chroma(low = true)
            assertTrue("Flame Brand should lose color at two power. Full=$full low=$dimmed", dimmed < full * .55)
            publish(20, held = false)
            val refilled = chroma(low = false)
            assertTrue("Refill should restore the original colors. Full=$full refilled=$refilled", abs(refilled - full) < 3)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun selectingAndDeselectingRaidCardRendersIntermediateFrames() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val fight = states().first { it.first == "fight" }.second
            val raid = requireNotNull(fight.raid)
            fun publish(selected: Boolean, reduced: Boolean) {
                val page = JSONObject(CocosRaidScreen.build(fight, host, Balance.default,
                    if (selected) "card/${raid.hand.first()}" else null, raid.receivedAtMs, reduced))
                // Only the hand should move during the whole-frame comparison.
                page.getJSONObject("hud").put("roomMs", 0)
                val groups = page.getJSONArray("groups")
                val hand = (0 until groups.length()).map(groups::getJSONObject).single { it.getString("id") == "hand" }
                page.put("groups", org.json.JSONArray().put(hand))
                instrumentation.runOnMainSync { CocosReplayBridge.publishPage(page.toString()) }
            }

            val surface = activity.glSurfaceView
            fun capture(): IntArray {
                val bitmap = Bitmap.createBitmap(240, 240 * surface.height / surface.width, Bitmap.Config.ARGB_8888)
                val ready = CountDownLatch(1)
                var status = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(surface, bitmap, { status = it; ready.countDown() }, mainHandler)
                check(ready.await(2, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS)
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                bitmap.recycle()
                return pixels
            }

            publish(false, true)
            val portrait = activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            frame(activity, portrait).recycle()
            SystemClock.sleep(300)
            val resting = capture()
            publish(true, true)
            SystemClock.sleep(300)
            val raised = capture()
            assertTrue("Selected artwork matches the resting frame", !resting.contentEquals(raised))

            for (selected in listOf(false, true)) {
                val start = if (selected) resting else raised
                val finish = if (selected) raised else resting
                publish(selected, false)
                val deadline = SystemClock.elapsedRealtime() + 800
                var intermediate = 0
                var settled = false
                var previous = start
                while (!settled && SystemClock.elapsedRealtime() < deadline) {
                    val image = capture()
                    settled = image.contentEquals(finish)
                    if (!settled && !image.contentEquals(start) && !image.contentEquals(previous)) intermediate++
                    previous = image
                }
                assertTrue("selected=$selected, distinct intermediate frames=$intermediate, settled=$settled",
                    settled && intermediate >= 2)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun prizeHistoryProtectsOtherHeroesAndRendersRegisteredQr() {
        // Only in-memory records: these fixture codes never register on the mesh.
        val mage = ArenaSide("hazel", "D-TEST", "Hazel", "mage", 1)
        val foe = ArenaSide("mira", "D-FOE", "Mira", "cleric", 2)
        val mine = LocalClaim(code = "RR-7KQ4-2M9X-PA7", kind = "arena", recordId = "fixture-match",
            heroId = mage.heroId, characterName = mage.characterName, atMs = 120_000, damage = 70)
        val other = mine.copy(code = ClaimCode.generate(), heroId = foe.heroId, characterName = foe.characterName)
        val pending = mine.copy(code = ClaimCode.generate(), kind = "run", recordId = "pending-run")
        val history = listOf(pending, other, mine)
        val hash = requireNotNull(ClaimCode.digestOf(mine.code))
        ClaimHashes.put(mine.code, hash)
        ClaimHashes.put(pending.code, requireNotNull(ClaimCode.digestOf(pending.code)))
        val match = ArenaRecord(mine.recordId, mine.atMs, null, mage, foe, ArenaResult.WIN, 10, 70, true, hash)
        val mark = ClaimRecord(hash, RecordKind.ARENA, mine.recordId, "TEST", 123_000)
        val records = StatsRecords(arena = listOf(match), claims = listOf(mark, mark.copy(hostCode = "TEST2")))
        val savingPrize = CocosArenaPrize.from(StatsModels.codeRow(mine, hash, StatsRecords()))
        assertNull(savingPrize.code)
        assertTrue(savingPrize.qr.isEmpty())
        val savedPrize = CocosArenaPrize.from(StatsModels.codeRow(mine, hash, records))
        assertEquals(mine.code, savedPrize.code)
        assertTrue(savedPrize.qr.size >= 21 && savedPrize.claimed.contains("CLAIMED TWICE"))
        fun snapshot(hero: String?, data: StatsRecords, expanded: String? = null) =
            JSONObject(myCodesPage(hero, history, data, expanded))

        assertTrue(!snapshot(mage.heroId, StatsRecords(), hash).toString().contains(mine.code))
        assertEquals(0, snapshot(null, records, hash).getJSONArray("cards").length())
        assertTrue(!snapshot(foe.heroId, records, hash).toString().contains(mine.code))
        assertTrue(!snapshot(mage.heroId, records).getJSONArray("cards").getJSONObject(0).has("qr"))
        val opened = snapshot(mage.heroId, records, hash)
        assertTrue(!opened.toString().contains(other.code) && !opened.toString().contains(pending.code))
        val cards = opened.getJSONArray("cards")
        assertEquals(2, cards.length())
        assertEquals(mine.code, cards.getJSONObject(0).getString("code"))
        assertEquals("WIN", cards.getJSONObject(0).getString("outcome"))
        assertEquals("CLAIMED TWICE", cards.getJSONObject(0).getString("claimed"))
        assertTrue(cards.getJSONObject(0).getString("note").contains("Bots played"))
        assertTrue(cards.getJSONObject(0).getJSONArray("qr").length() >= 21)
        assertTrue(!cards.getJSONObject(1).has("action"))
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val portrait = activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val initial = frame(activity, portrait)
            instrumentation.runOnMainSync { CocosReplayBridge.publishPage(opened.toString()) }
            val rendered = frame(activity, portrait, initial)
            initial.recycle()
            File(context.getExternalFilesDir(null), "prize-history-fixture.png").outputStream().use {
                assertTrue(rendered.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            rendered.recycle()

            val duel = com.ditto.runeraid.replay.ArenaReplayEngine(Balance.default, 10_000).advanceTo(0)
            val viewport = CocosReplayViewport.fromPixels(activity.glSurfaceView.width, activity.glSurfaceView.height,
                activity.resources.displayMetrics.density, activity.resources.configuration.fontScale)
            var revision = 0L
            fun publishResult(prize: CocosArenaPrize) {
                val finished = CocosReplayState(CocosReplayPhase.FINISHED, 30_000L, 0, duel.local, duel.opponent,
                    result = ArenaResult.WIN, prize = prize)
                val json = CocosReplayJson.encode(CocosReplaySnapshotFactory.create(finished, viewport, false,
                    ++revision, Balance.default))
                if (prize.code == null) assertTrue("Pending Arena code leaked", !json.contains(mine.code))
                instrumentation.runOnMainSync { CocosReplayBridge.publishPage(json) }
            }
            publishResult(savingPrize)
            val saving = frame(activity, portrait)
            File(context.getExternalFilesDir(null), "arena-saving.png").outputStream().use {
                assertTrue(saving.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            publishResult(savedPrize)
            val registered = frame(activity, portrait, saving)
            File(context.getExternalFilesDir(null), "arena-prize.png").outputStream().use {
                assertTrue(registered.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            saving.recycle()
            registered.recycle()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun leaderboardRespectsEventRankingAndTopTen() {
        val runs = (1..12).map { i ->
            val name = if (i == 11) "Mira 🧙" else "Hero $i"
            val player = RunPlayerRow("hero-$i", "D-$i", name, "mage", 1, false, 10 * i, i, 0, null)
            RunRecord.create("run-$i", 1000, 60_000L + i, "TEST", "Table $i",
                if (i == 12) "Other event" else "Game Night", "hard", RunOutcome.WON, 1000 * i, 3, listOf(player))
        }
        val records = StatsRecords(runs = runs + runs.last().copy(runId = "practice", score = 1_000_000, hasBots = true))
        val eventJson = leaderboardPage(records, "Game Night", false)
        fun leaders(snapshot: String) = JSONObject(snapshot).getJSONArray("sections").getJSONObject(0).getJSONArray("entries")
        assertEquals(10, leaders(eventJson).length())
        assertEquals("Mira 🧙", leaders(eventJson).getJSONObject(0).getString("name"))
        val allTime = leaders(leaderboardPage(records, "Game Night", true))
        assertEquals("12,000", allTime.getJSONObject(0).getString("value"))
        assertEquals("Hero 12", allTime.getJSONObject(0).getString("name"))
        assertEquals(0, JSONObject(leaderboardPage(records, "No such event", false)).getJSONArray("sections").length())

        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("splash", false)) as MainActivity
        try {
            instrumentation.runOnMainSync { CocosReplayBridge.closeNavigation() }
            val portrait = activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val before = frame(activity, portrait)
            instrumentation.runOnMainSync { CocosReplayBridge.publishPage(eventJson) }
            val rendered = frame(activity, portrait, before)
            before.recycle()
            File(context.getExternalFilesDir(null), "leaderboard-fixture.png").outputStream().use {
                assertTrue(rendered.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            rendered.recycle()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    /** Wait for the GL surface, orientation, and a visibly different frame before taking the screenshot. */
    private fun frame(activity: MainActivity, portrait: Boolean, previous: Bitmap? = null): Bitmap {
        val deadline = SystemClock.elapsedRealtime() + 8_000
        val surface = activity.glSurfaceView
        var candidate: Bitmap? = null
        var stableSince = 0L
        do {
            val width = surface.width
            val height = surface.height
            if (surface.holder.surface.isValid && width > 0 && height > 0 && (width < height) == portrait) {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val copied = CountDownLatch(1)
                var result = PixelCopy.ERROR_UNKNOWN
                PixelCopy.request(surface, bitmap, { status ->
                    result = status
                    copied.countDown()
                }, mainHandler)
                check(copied.await(2, TimeUnit.SECONDS)) { "PixelCopy timed out" }
                if (result == PixelCopy.SUCCESS && visibleChange(bitmap, previous)) {
                    val last = candidate
                    val time = SystemClock.elapsedRealtime()
                    if (last == null || visibleChange(bitmap, last)) stableSince = time
                    last?.recycle()
                    if (time - stableSince >= 250) return bitmap
                    candidate = bitmap
                } else {
                    bitmap.recycle()
                    candidate?.recycle()
                    candidate = null
                }
            }
            SystemClock.sleep(100)
        } while (SystemClock.elapsedRealtime() < deadline)
        candidate?.recycle()
        error("The Cocos surface did not present a new ${if (portrait) "portrait" else "landscape"} frame")
    }

    private fun visibleChange(frame: Bitmap, previous: Bitmap?): Boolean {
        var changed = 0
        for (row in 1..40) {
            for (column in 1..40) {
                val x = frame.width * column / 41
                val y = frame.height * row / 41
                val rgb = frame.getPixel(x, y)
                val old = previous?.getPixel(x * previous.width / frame.width, y * previous.height / frame.height) ?: 0
                fun difference(shift: Int) = abs(((rgb ushr shift) and 255) - ((old ushr shift) and 255))
                if (difference(16) + difference(8) + difference(0) > 48) changed++
            }
        }
        return changed >= 16
    }

    private fun prizeStatus(claim: LocalClaim, recorded: Boolean): StatsModels.CodeRow {
        val hash = requireNotNull(ClaimCode.digestOf(claim.code))
        val players = listOf(RunPlayerRow("hazel", "D-TEST", "Hazel", "warrior", 1, false, 112, 0, 1, hash))
        val run = RunRecord.create(claim.recordId, 1000, 57_000, "TEST", "Demo table", "Game Night", "hard",
            RunOutcome.WON, 1200, 3, players)
        val records = StatsRecords(runs = if (recorded) listOf(run) else emptyList())
        return StatsModels.codeRow(claim, hash, records)
    }

    private val host = HubPeer(
        peerKey = "host", deviceName = "iPad",
        openTopics = setOf(StreamTopic.CTRL, StreamTopic.LIVE),
        rttMs = 24, rttMedianMs = 21, rttHistory = listOf(18, 21, 31, 19, 25, 22, 24),
        transports = listOf("LAN"), receivedPerSec = mapOf(StreamTopic.CTRL to 2, StreamTopic.LIVE to 10),
    )

    private fun states(): List<Pair<String, TableUiState>> {
        val now = SystemClock.elapsedRealtime()
        val balance = Balance.default
        fun hero(slot: Int, name: String, classId: String, portraitId: Int) = HeroView(
            slot = slot, name = name, classId = classId, portraitId = portraitId,
            hp = 78, maxHp = 100, downMs = 0, shielded = false, guarded = false, taunting = false,
            vote = Difficulty.HARD,
        )
        val party = listOf(hero(0, "Hazel", "warrior", 1), hero(1, "Mira", "cleric", 4))
        val seated = RaidView(
            monsters = emptyList(), heroes = party, loot = emptyList(), score = 0,
            powerTenths = 80, hand = emptyList(), mySlot = 0, receivedAtMs = now,
        )
        val lobby = TableUiState(
            code = "TEST", phase = TablePhase.Connected(0), raid = seated, hostPeerKey = host.peerKey,
            difficulty = Difficulty.HARD, hostEvent = TableEvent("Game Night", "Demo table"),
        )
        val monster = MonsterView(
            index = 0, wireId = balance.monsters.first().wireId, hpPercent = 67,
            glow = Element.FIRE, frozen = false, marked = true, poisoned = false,
            ability = 701, abilityTarget = 0, abilityMs = 2_800, abilityWindupMs = 4_000,
        )
        val battle = lobby.copy(
            roomIndex = 0, roomCount = 3, roomWing = "fungal_cavern",
            raid = seated.copy(
                monsters = listOf(monster), hand = listOf("cleave", "shatter_strike", "flame_brand", "shield_wall")
                    .map { balance.card(it).wireId },
                roomMsLeft = 48_000, belt = listOf(balance.lootItem("health_potion").wireId), interruptReady = true,
            ),
        )
        val stats = RoomResultsBoard.Stats(60, 0, 1)
        val board = RoomResultsBoard(
            roomIndex = 1, kind = "treasure", wingName = "Crypt", roomCount = 3, roomPoints = 300,
            score = 700, roomMs = 20_000, runMs = 56_000, combos = 2, runCombos = 3,
            rows = listOf(
                RoomResultsBoard.Row(0, stats, stats.copy(damage = 112), false, false),
                RoomResultsBoard.Row(1, stats.copy(damage = 0, healing = 22), stats.copy(healing = 49), true, false),
            ),
            ready = 1, needed = 2, msLeft = 9_000, lastRoom = false, receivedAtMs = now,
        )
        val loot = LootView(17, balance.lootItem("health_potion").wireId, "Health Potion")
        val cleared = battle.copy(
            roomIndex = 1, roomKind = "treasure", roomWing = "crypt",
            raid = battle.raid!!.copy(treasure = listOf(loot), loot = listOf(loot), score = 700),
            roomResults = board, canContinue = true, betweenRooms = true,
        )
        val victory = cleared.copy(
            roomIndex = 2, roomKind = "boss", betweenRooms = false, canContinue = false,
            roomResults = board.copy(roomIndex = 2, kind = "boss", lastRoom = true, score = 1_200),
            runClaim = LocalClaim(code = "RR-7KQ4-2M9X-PA7", kind = "run", recordId = "fixture-run", characterName = "Hazel"),
            results = RaidResults(defeat = false, roomsCleared = 3, score = 1_200, victory = true, roomCount = 3),
        )
        val dead = battle.copy(raid = requireNotNull(battle.raid).copy(heroes = listOf(
            party.first().copy(hp = 0, life = HeroLife.DEAD), party.last())))
        val defeat = dead.copy(results = RaidResults(defeat = true, roomsCleared = 0, score = 1300, roomCount = 3))
        return listOf("lobby" to lobby, "fight" to battle, "dead" to dead, "watching" to dead, "defeat" to defeat,
            "results" to cleared, "saving" to victory, "end" to victory)
    }
}
