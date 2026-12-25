package com.ditto.runeraid.cocos

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.ditto.runeraid.net.EffectsChoice
import com.ditto.runeraid.net.EffectsLevel
import com.ditto.runeraid.net.GameModeKind
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.effectsLevel
import com.ditto.runeraid.replay.ArenaReplay
import com.ditto.runeraid.rules.Balance

internal interface CocosArenaDriver {
    /** A tap, or a card flung onto no hero: where a tap goes (the Arena's opponent; the tournament core's `defaultTarget`). */
    fun cast(cardId: String)
    fun aim(cardId: String, progress: Float)
    fun endAim()
    fun leave()
    /** The page a left match returns to (Decision 5): the Arena's ARENA; the tournament duel's TOURNAMENT. */
    val returnPage: String get() = "ARENA"
    /**
     * Task 6: a card dropped on the hero in [slot] (2v2's drop targets). The Arena has no targets (its one opponent's rect
     * reports no slot), so its cast goes to the opponent as before.
     */
    fun castAt(cardId: String, slot: Int) = cast(cardId)
    /** Task 6: a card dragged over the hero in [slot] (null: over no hero). */
    fun aimAt(cardId: String, slot: Int?, progress: Float) = aim(cardId, progress)
    /** The match's numbers for the snapshot (fold-in 4: a 2v2 match's costs and HP); null: [Balance.default] (the Arena). */
    val balance: Balance? get() = null
}

/**
 * Java-friendly process singleton for MainActivity. The logical game/replay state lives here,
 * outside the C++ scene, so activity/EGL recreation only changes the render target.
 */
object CocosReplayBridge {
    private const val TAG = "RuneRaid"
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** Runs [block] on the main thread: now when already there, else posted (the one main-thread handler; Task 7 fold-in 3). */
    internal fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
    private val scheduler = object : CocosReplayScheduler {
        override fun postDelayed(delayMs: Long, runnable: Runnable) {
            mainHandler.postDelayed(runnable, delayMs)
        }

        override fun cancel(runnable: Runnable) {
            mainHandler.removeCallbacks(runnable)
        }
    }

    private var appContext: Context? = null
    private var controller: CocosReplayController? = null
    private var liveDriver: CocosArenaDriver? = null
    private var liveState: CocosReplayState? = null
    private var liveRevision = 0L
    private var attached: MainActivity? = null
    private var latestJson: String? = null
    private var matchOverlayJson: String? = null
    private var viewport = CocosReplayViewport.fromPixels(360, 640, 1f, 1f)
    private var inRaidRoom = false
    private var selected = false
    private var effectsChoice = EffectsChoice.AUTO
    private var gameMode = GameModeKind.UNSUPPORTED
    private var animationsOff = false
    private var loggedPhase: CocosReplayPhase? = null
    private val pendingPreloadPaths = LinkedHashSet<String>()
    private val pendingReleasePaths = LinkedHashSet<String>()

    private var navigation: PlayerNavigation? = null
    /**
     * The tournament page's gate, one per process (it outlives a navigation reopened by an activity recreation, so the
     * match client's screen flag follows the page actually shown). Internal for the JVM tests.
     */
    internal var tournamentGate: TournamentPageGate? = null

    /**
     * [tournament]: the kotlinDitto flavor's PvP Tournament ([CocosTournament]); the cppDitto flavor passes none (no
     * TOURNAMENT button). `main` never names the android/net tournament classes, which cppDitto lacks.
     */
    internal fun openNavigation(
        scope: kotlinx.coroutines.CoroutineScope, launch: LaunchExtras,
        table: com.ditto.runeraid.net.TableClient, arena: com.ditto.runeraid.net.ArenaClient,
        service: com.ditto.runeraid.net.DittoService, roster: com.ditto.runeraid.net.CharacterRoster,
        tournament: CocosTournament? = null,
        start: (() -> Unit) -> Unit,
    ) {
        navigation?.close()
        val context = checkNotNull(appContext)
        val prefs = context.getSharedPreferences(CocosPrefsStore.PREFS_NAME, Context.MODE_PRIVATE)
        // Decision 6: YOU'RE UP buzzes 300 ms and plays the notification sound, only while the tournament page shows.
        val gate = tournament?.let { t ->
            tournamentGate?.takeIf { it.tournament === t } ?: TournamentPageGate(t) { CocosHaptics.callAlert(context) }
        }
        tournamentGate = gate
        val pages = PlayerNavigation(table, arena, service, roster, prefs, start, tournament, gate,
            missingPermissions = { PocNetworkingLauncher.missingPermissions(context) })
        navigation = pages
        backHandler = {
            // Decision 5: a tournament duel's Back is the TOURNAMENT page's (blocked during my duel, stops watching).
            when (CocosLiveRoute.back(matchOverlayJson != null, liveDriver, controller != null)) {
                CocosLiveRoute.Back.PAGES -> pages.press()
                CocosLiveRoute.Back.LEAVE -> { leave(); CocosBack.Press.MOVED }
            }
        }
        textInputListener = pages::input
        textInputFilter = pages::filterInput
        pages.open(scope, launch)
    }

    @JvmStatic
    fun hasPlayerNavigation() = navigation != null

    @JvmStatic
    fun setPlayerVisible(visible: Boolean) { navigation?.setVisible(visible) }

    @JvmStatic
    @Synchronized
    fun closeNavigation() {
        navigation?.close()
        navigation = null
        // The activity finished (final review 2): nothing shows, so the match client stops and YOU'RE UP stays quiet. A
        // recreation never comes here (MainActivity closes only when finishing; openNavigation closes the old pages itself
        // and keeps the gate), so a running duel is not stopped by one.
        tournamentGate?.pageShown("")
        matchOverlayJson = null
        inRaidRoom = false
        backHandler = null
        textInputListener = null
        textInputFilter = null
        controller?.stop()
        controller = null
        latestJson = null
    }

    /** Device tests: every action C++ or a dialog reports, before it is handled. */
    @Volatile internal var onPick: ((String) -> Unit)? = null

    @JvmStatic
    fun pick(action: String) {
        onPick?.invoke(action)
        if (action == "arena-result/leave") leave()
        else mainHandler.post { navigation?.action(action) }
    }

    @Synchronized
    internal fun publishPage(json: String, overMatch: Boolean = false) {
        if (liveDriver != null && overMatch) matchOverlayJson = json
        else if (liveDriver == null && controller == null) latestJson = json
        else return
        pushLatest()
    }

    @Synchronized
    @JvmStatic
    fun settingsBackdrop(): String =
        (if (matchOverlayJson != null) latestJson else null) ?: navigation?.settingsBackdrop.orEmpty()

    @Synchronized
    internal fun updateMenuBehindSettings(menu: String) {
        if (liveDriver == null && controller == null) attached?.nativeRenderReplay(menu, true)
    }

    @Synchronized
    internal fun hasNavigableMatch() = liveDriver != null && navigation != null

    @Synchronized
    internal fun closeMatchSettings() {
        matchOverlayJson = null
        pushLatest()
    }

    internal fun leaveMatchFromSettings() {
        val driver = liveDriver ?: return
        stopLive(driver)
        driver.leave()
    }

    @Volatile
    internal var backHandler: (() -> CocosBack.Press)? = null

    @JvmStatic
    @Synchronized
    fun init(app: RuneRaidApp) {
        appContext = app.applicationContext
    }

    @JvmStatic
    @Synchronized
    fun consumeSplash(): Boolean {
        val app = appContext as? RuneRaidApp ?: return false
        if (app.splashShown) return false
        app.splashShown = true
        return true
    }

    @JvmStatic
    fun displayDensity() = appContext?.resources?.displayMetrics?.density ?: 1f

    @JvmStatic
    fun animationDurationScale() = appContext?.let {
        android.provider.Settings.Global.getFloat(it.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } ?: 1f

    @JvmStatic
    fun displayFontScale() = appContext?.resources?.configuration?.fontScale ?: 1f

    @JvmStatic
    @Synchronized
    fun queuePreloadAssets(paths: List<String>) {
        pendingPreloadPaths.addAll(paths)
    }

    @JvmStatic
    @Synchronized
    fun releaseTextures(paths: List<String>) {
        pendingReleasePaths.addAll(paths)
    }

    @JvmStatic
    fun drainPendingPreloadPaths(): List<String> = synchronized(this) {
        if (pendingPreloadPaths.isEmpty()) emptyList()
        else pendingPreloadPaths.toList().also { pendingPreloadPaths.clear() }
    }

    @JvmStatic
    fun drainPendingReleasePaths(): List<String> = synchronized(this) {
        if (pendingReleasePaths.isEmpty()) emptyList()
        else pendingReleasePaths.toList().also { pendingReleasePaths.clear() }
    }

    @JvmStatic
    /** The system Back: true when the app took it; plays `ui.back` only when it went somewhere ([CocosBack.systemBack]). */
    fun handleBackPressed(): Boolean = CocosBack.systemBack(backHandler?.invoke() ?: CocosBack.Press.NONE, CocosSound::cue)

    @JvmStatic
    fun buzz(ms: Long) {
        CocosHaptics.buzz(appContext ?: attached, ms)
    }

    @JvmStatic
    fun buzzWarning() {
        CocosHaptics.buzzWarning(appContext ?: attached)
    }

    @JvmStatic
    @Synchronized
    fun applyLaunchExtras(extras: LaunchExtras) {
        // Extended in Batch 2/3 when all-route UI & networking controllers are wired.
    }

    @JvmStatic
    @Synchronized
    fun isReducedEffects(): Boolean = effectsLevel(gameMode, effectsChoice, animationsOff) == EffectsLevel.REDUCED

    /** The system's "Remove animations" is on (animator duration scale 0): always the reduced level. */
    @Synchronized
    internal fun animationsOff(): Boolean = animationsOff

    @Synchronized
    internal fun batteryMode(): Boolean = gameMode == GameModeKind.BATTERY

    /** Re-reads "Remove animations" (MainActivity, with Game Mode: on resume and when the window gets focus back). */
    @JvmStatic
    @Synchronized
    fun refreshAnimationsOff() {
        val off = animationDurationScale() == 0f
        if (animationsOff == off) return
        val wasReduced = isReducedEffects()
        animationsOff = off
        navigation?.menuMotionChanged()
        val reduced = isReducedEffects()
        Log.i(TAG, "animations off=$animationsOff mode=$gameMode choice=$effectsChoice reduced=$reduced")
        if (wasReduced != reduced) {
            controller?.setReducedEffects(reduced)
            if (liveDriver != null) liveState?.let(::publishLiveState)
        }
    }

    @Synchronized
    internal fun gameModeName(): String = when (gameMode) {
        GameModeKind.PERFORMANCE -> "Performance"
        GameModeKind.STANDARD -> "Standard"
        GameModeKind.BATTERY -> "Battery saver"
        GameModeKind.UNSUPPORTED -> "Not available"
    }

    @JvmStatic
    @Synchronized
    fun setEffectsChoice(arg: String?) {
        val next = EffectsChoice.fromArg(arg) ?: EffectsChoice.AUTO
        if (effectsChoice == next) return
        val wasReduced = isReducedEffects()
        effectsChoice = next
        val reduced = isReducedEffects()
        Log.i(TAG, "effects choice=$effectsChoice mode=$gameMode reduced=$reduced")
        if (wasReduced != reduced) {
            controller?.setReducedEffects(reduced)
            if (liveDriver != null) liveState?.let(::publishLiveState)
        }
    }

    @JvmStatic
    @Synchronized
    fun setGameMode(gameManagerMode: Int) {
        setGameMode(GameModeKind.fromGameManager(gameManagerMode))
    }

    @JvmStatic
    @Synchronized
    fun setGameMode(next: GameModeKind) {
        if (gameMode == next) return
        val wasReduced = isReducedEffects()
        gameMode = next
        navigation?.menuMotionChanged()
        val reduced = isReducedEffects()
        Log.i(TAG, "game mode=$gameMode choice=$effectsChoice reduced=$reduced")
        if (wasReduced != reduced) {
            controller?.setReducedEffects(reduced)
            if (liveDriver != null) liveState?.let(::publishLiveState)
        }
    }

    @JvmStatic
    fun supports(id: String?): Boolean = id == ArenaReplay.ID

    /** Returns true for a new replay, false when the active/finished replay was left untouched. */
    @JvmStatic
    @Synchronized
    fun start(id: String, activity: MainActivity): Boolean {
        require(id == ArenaReplay.ID) { "Unknown Cocos replay: $id" }
        require(liveDriver == null) { "Cannot start offline replay while live Arena is active" }
        attached = activity
        val current = controller
        if (current?.isSessionActive == true) {
            pushLatest()
            return false
        }
        val replay = CocosReplayController(
            scheduler = scheduler,
            now = SystemClock::elapsedRealtime,
            initialViewport = viewport,
            initialSelected = selected,
            initialReducedEffects = isReducedEffects(),
        ) { snapshot ->
            latestJson = CocosReplayJson.encode(snapshot)
            if (snapshot.phase != loggedPhase) {
                Log.i(TAG, "arena replay ${snapshot.id}: ${snapshot.phase} elapsed=${snapshot.elapsedMs} result=${snapshot.result}")
                loggedPhase = snapshot.phase
            }
            pushLatest()
        }
        controller = replay
        loggedPhase = null
        return replay.start(id)
    }

    @Synchronized
    internal fun startLive(driver: CocosArenaDriver) {
        controller?.stop()
        controller = null
        matchOverlayJson = null
        liveDriver = driver
        liveState = null
        liveRevision = 0L
        latestJson = null
        selected = false
        loggedPhase = null
    }

    /** [sourceNanos]: `System.nanoTime()` when the update reached Kotlin (Task 7's update latency; default: now). */
    @Synchronized
    internal fun publishLiveState(state: CocosReplayState, sourceNanos: Long = System.nanoTime(), fromUpdate: Boolean = false) {
        if (liveDriver == null) return
        liveState = state
        if (state.phase != CocosReplayPhase.LIVE) selected = false
        val snapshot = liveSnapshot(state, ++liveRevision)
        val matchJson = CocosReplayJson.encode(snapshot.copy(settingsShortcut = navigation != null, sourceNanos = sourceNanos,
            sourceFromUpdate = fromUpdate))
        latestJson = matchJson
        if (snapshot.phase != loggedPhase) {
            Log.i(TAG, "arena live ${state.matchId ?: snapshot.id}: ${snapshot.phase} elapsed=${snapshot.elapsedMs} result=${snapshot.result}")
            loggedPhase = snapshot.phase
        }
        attached?.nativeRenderReplay(matchJson, matchOverlayJson != null)
        // Game sound: a live duel's music, from the snapshot (no JSON parse per frame; repeats are dropped).
        CocosSound.music(CocosMusic.duel(tournament = snapshot.id == CocosMusic.TOURNAMENT_ID))
    }

    /** The live match's snapshot of [state]: the live driver's numbers (a 2v2 match's costs and HP), else the Arena's. */
    @Synchronized
    internal fun liveSnapshot(state: CocosReplayState, revision: Long = liveRevision): CocosReplaySnapshot =
        CocosReplaySnapshotFactory.create(
            state = state,
            viewport = viewport,
            selected = selected,
            revision = revision,
            balance = liveDriver?.balance ?: Balance.default,
            reducedEffects = isReducedEffects(),
        )

    @Synchronized
    internal fun stopLive(driver: CocosArenaDriver) {
        if (liveDriver !== driver) return
        matchOverlayJson = null
        liveDriver = null
        liveState = null
        liveRevision = 0L
        latestJson = null
        selected = false
        loggedPhase = null
    }

    /** Immediately sends the current revision to a new activity without advancing or restarting the replay. */
    @JvmStatic
    @Synchronized
    fun attach(activity: MainActivity) {
        attached = activity
        applyPortraitHold()
        pushLatest()
    }

    /** Only the currently attached activity can detach itself. This deliberately does not stop the replay. */
    @JvmStatic
    @Synchronized
    fun detach(activity: MainActivity) {
        if (attached === activity) attached = null
    }

    /** Freezes the visible state; a later attach still receives it. */
    @JvmStatic
    @Synchronized
    fun stop() {
        controller?.stop()
    }

    /** Native result/cancel-button callback. UI teardown returns to the Android task without changing rules. */
    @JvmStatic
    fun leave() {
        mainHandler.post {
            val driver: CocosArenaDriver?
            val activity: MainActivity?
            synchronized(this) {
                matchOverlayJson = null
                driver = liveDriver
                activity = attached
                if (driver != null) {
                    liveDriver = null
                    liveState = null
                    liveRevision = 0L
                    latestJson = null
                    selected = false
                    loggedPhase = null
                } else {
                    stop()
                    controller = null
                    latestJson = null
                    selected = false
                    loggedPhase = null
                }
            }
            driver?.leave()
            if (navigation != null) {
                navigation?.returnTo(CocosLiveRoute.afterLeave(driver))
            } else {
                activity?.nativeClearReplay()
                activity?.finish()
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun setViewport(widthPx: Int, heightPx: Int, density: Float, fontScale: Float) {
        // The Compose Arena decides "tablet" from the device's smallestScreenWidthDp, not from the window; use the same
        // value when the attached activity can tell us, so the two renderers agree on every device.
        val smallestWidthDp = attached?.resources?.configuration?.smallestScreenWidthDp
        applyPortraitHold()
        val next = CocosReplayViewport.fromPixels(widthPx, heightPx, density, fontScale, smallestWidthDp)
        if (viewport == next) return
        viewport = next
        controller?.setViewport(next)
        if (liveDriver != null) liveState?.let(::publishLiveState)
    }

    @JvmStatic
    @Synchronized
    fun setSelected(value: Boolean) {
        if (selected == value) return
        selected = value
        controller?.setSelected(value)
        if (liveDriver != null) liveState?.let(::publishLiveState)
    }

    /** C++'s cast (Task 6): [slot] the hero the card was dropped on, or -1 for a tap or a card flung onto no hero. */
    @JvmStatic
    fun cast(cardId: String, slot: Int) {
        val driver = synchronized(this) { liveDriver } ?: return
        if (slot >= 0) driver.castAt(cardId, slot) else driver.cast(cardId)
    }

    /** C++'s aim (Task 6): [slot] the hero under the dragged card, or -1 over none. */
    @JvmStatic
    fun aim(cardId: String, slot: Int, progress: Float) {
        val driver = synchronized(this) { liveDriver } ?: return
        if (slot >= 0) driver.aimAt(cardId, slot, progress) else driver.aim(cardId, progress)
    }

    @JvmStatic
    fun endAim() {
        val driver = synchronized(this) { liveDriver } ?: return
        driver.endAim()
    }

    @Synchronized
    internal fun setInRoom(inRoom: Boolean) {
        inRaidRoom = inRoom
        applyPortraitHold()
    }

    private fun applyPortraitHold() {
        val activity = attached ?: return
        val hold = com.ditto.runeraid.net.ScreenFit.lockPortrait(
            inRoom = inRaidRoom, smallestWidthDp = activity.resources.configuration.smallestScreenWidthDp,
        )
        activity.setPortraitLock(hold)
    }

    @JvmStatic
    fun setKeepScreenOn(keepOn: Boolean) {
        mainHandler.post {
            val activity = synchronized(this) { attached } ?: return@post
            activity.setKeepScreenOn(keepOn)
        }
    }

    internal fun confirmClearPlayers(onConfirm: () -> Unit) {
        val activity = attached ?: return
        android.app.AlertDialog.Builder(activity)
            .setTitle("Clear every player from this device?")
            .setMessage("Every hero on this device is removed and the next person starts fresh. Saved run records aren't touched.")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Clear players") { _, _ -> onConfirm() }
            .show()
    }

    internal fun copyPrizeCode(code: String) {
        val activity = attached ?: return
        val clip = ClipData.newPlainText("Rune Raid prize code", code)
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33)
            android.widget.Toast.makeText(activity, "Prize code copied", android.widget.Toast.LENGTH_SHORT).show()
    }

    @JvmStatic
    fun requestPermissions() {
        mainHandler.post {
            val activity = synchronized(this) { attached } ?: return@post
            activity.requestSyncPermissions()
        }
    }

    @JvmStatic
    fun showTextInput(
        fieldId: String,
        title: String,
        initialText: String,
        hint: String,
        maxLength: Int,
        allCaps: Boolean,
        /** The uppercase visible-password keyboard, each key through [filterTextInput] (the TEAM CODE field). */
        codeKeyboard: Boolean = false,
        /** Enter / Go fills the field, then this action is picked (JOIN A TEAM); OK only fills it. */
        submitAction: String? = null,
    ) {
        mainHandler.post {
            val activity = synchronized(this) { attached } ?: return@post
            activity.showTextInputDialog(fieldId, title, initialText, hint, maxLength, allCaps, codeKeyboard, submitAction)
        }
    }

    /** A filtered dialog's text after each key (MainActivity's watcher): the navigation's rule, or as typed. */
    @JvmStatic
    fun filterTextInput(fieldId: String, text: String): String = textInputFilter?.invoke(fieldId, text) ?: text

    @Volatile
    internal var textInputFilter: ((fieldId: String, text: String) -> String)? = null

    @JvmStatic
    fun onTextInputResult(fieldId: String, text: String, submitted: Boolean) {
        Log.i(TAG, "text input field=$fieldId submitted=$submitted len=${text.length}")
        textInputListener?.invoke(fieldId, text, submitted)
    }

    @Volatile
    internal var textInputListener: ((fieldId: String, text: String, submitted: Boolean) -> Unit)? = null

    private fun pushLatest() {
        val activity = attached ?: return
        val text = matchOverlayJson ?: latestJson ?: return
        activity.nativeRenderReplay(text, false)
        // Game sound: the page's music (SETTINGS keeps what plays behind it).
        val behind = if (matchOverlayJson != null) latestJson else navigation?.settingsBackdrop
        CocosSound.music(CocosMusic.choice(text, behind))
    }
}
