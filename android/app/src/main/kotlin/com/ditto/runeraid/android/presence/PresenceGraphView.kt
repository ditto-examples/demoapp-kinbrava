package com.ditto.runeraid.android.presence

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ditto.runeraid.android.Portraits
import com.ditto.runeraid.net.CLOUD_NODE_DISPLAY_NAME
import com.ditto.runeraid.net.DashKey
import com.ditto.runeraid.net.EXPANDED_RADIUS_SCALE
import com.ditto.runeraid.net.LayoutEdgeInput
import com.ditto.runeraid.net.LayoutResult
import com.ditto.runeraid.net.LinkType
import com.ditto.runeraid.net.NodeLook
import com.ditto.runeraid.net.PeerNode
import com.ditto.runeraid.net.PresenceFocusPlanner
import com.ditto.runeraid.net.PresenceGraphModel
import com.ditto.runeraid.net.calculateRadialLayout
import com.ditto.runeraid.net.cardContains
import com.ditto.runeraid.net.centreDetailCard
import com.ditto.runeraid.net.dashIntervalsDp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Per-peer animation state; drawBehind reads the Animatables, so animation frames invalidate
 * the draw layer only, never composition. Jobs are cancelled before relaunching so racing
 * layout passes can't fight over one Animatable.
 */
internal class PeerAnimState(
    val position: Animatable<Offset, *>,
    val scale: Animatable<Float, *>,
    val alpha: Animatable<Float, *>,
    var target: Offset,
    var exiting: Boolean = false,
    var positionJob: Job? = null,
    var scaleJob: Job? = null,
    var alphaJob: Job? = null,
)

private const val ENTER_ANIM_MS = 400
private const val EXIT_ANIM_MS = 300
private const val LAYOUT_ANIM_MS = 500
private const val HIGHLIGHT_ANIM_MS = 150
private const val FIT_MARGIN_DP = 40f

// Node geometry (dp at 1x zoom).
private const val PILL_HEIGHT_DP = 24f
private const val PILL_PADDING_DP = 24f
private const val HERO_FRAME_DP = 46f
private const val HERO_GAP_DP = 3f
private const val PLATE_PAD_DP = 4f

/**
 * Presence graph: BFS rings, dashed Bézier edges per transport, pan / pinch / +/- zoom,
 * node dragging, focus mode and detail cards. Port of Ditto Edge Studio (Android)
 * `PresenceGraphView` in its full-mesh (Direct OFF) configuration: the Direct toggle, the
 * Direct-mode tap-to-isolate selection and its edge pulse are intentionally not ported.
 *
 * Taps: unfocused, a tap on a remote peer focuses it (its neighbourhood is re-laid out
 * around it, the rest dims); this device is never focusable. Focused, a tap on any peer
 * opens or closes its detail card. Exit focus with the banner's X or an empty-canvas tap.
 */
@Composable
internal fun PresenceGraphView(
    graphModel: PresenceGraphModel,
    focusedPeerId: String?,
    onFocusedPeerChange: (String?) -> Unit,
    className: (String) -> String?,
    modifier: Modifier = Modifier,
    controlsVisible: Boolean = true,
    onToggleControlsVisible: () -> Unit = {},
    searchMatchIds: Set<String>? = null,
    pendingFocusPeerId: String? = null,
    onPendingFocusConsumed: () -> Unit = {},
) {
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val peerStates: SnapshotStateMap<String, PeerAnimState> = remember { mutableStateMapOf() }
    val transform = remember { mutableStateOf(Transform.Identity) }
    val preFocusTransform = remember { mutableStateOf<Transform?>(null) }
    val draggingPeerId = remember { mutableStateOf<String?>(null) }
    val deferredLayout = remember { mutableStateOf<LayoutResult?>(null) }
    val sceneSizePx = remember { mutableStateOf(IntOffset.Zero) }
    // Once the user drives the camera (pinch, +/-), auto-fit stands down until "Reset".
    val userAdjustedZoom = remember { mutableStateOf(false) }
    val expandedPeerId = remember { mutableStateOf<String?>(null) }
    val cardSizePx = remember { mutableStateOf(IntOffset.Zero) }
    val cardMarginPx = with(density) { 16.dp.toPx() }

    // ── Node measurement (cached per label) ───────────────────────────────
    val measurer = rememberTextMeasurer()
    val pillStyle = remember { pixel(11.sp, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center) }
    val nameStyle = remember { pixel(11.sp, FontWeight.Bold, Ink).copy(textAlign = TextAlign.Center) }
    val tagStyle = remember { pixel(9.sp, FontWeight.Bold, Bg).copy(textAlign = TextAlign.Center) }
    val px = density.density
    val youTag = remember(measurer) { measureText(measurer, "YOU", tagStyle) }
    val measureCache = remember { mutableMapOf<String, NodeMeasurement>() }
    val measurements: Map<String, NodeMeasurement> = remember(graphModel.nodes) {
        graphModel.nodes.associate { node ->
            val look = node.look
            val cacheKey = "${look}|${node.isLocal}"
            node.peerId to measureCache.getOrPut(cacheKey) {
                when (look) {
                    is NodeLook.Hero -> measureHero(
                        measurer, look.name, nameStyle, HERO_FRAME_DP * px, HERO_GAP_DP * px, PLATE_PAD_DP * px,
                        tag = if (node.isLocal) youTag else null,
                    )
                    is NodeLook.Device -> measurePill(measurer, look.label, pillStyle, PILL_PADDING_DP * px, PILL_HEIGHT_DP * px)
                    is NodeLook.Host -> measurePill(measurer, look.label, pillStyle, PILL_PADDING_DP * px, PILL_HEIGHT_DP * px)
                    NodeLook.Cloud -> measurePill(measurer, CLOUD_NODE_DISPLAY_NAME, pillStyle, PILL_PADDING_DP * px, PILL_HEIGHT_DP * px)
                }
            }
        }
    }
    val portraits: Map<Int, ImageBitmap?> = remember(graphModel.nodes) {
        graphModel.nodes.mapNotNull { (it.look as? NodeLook.Hero)?.portraitId }.distinct().associateWith { Portraits.image(it) }
    }

    // Always the expanded (full-mesh) layout: wider rings, crowded layers packed into rings.
    val layoutResult = remember(graphModel, measurements) {
        val localId = graphModel.localPeerId ?: return@remember LayoutResult(emptyMap(), emptyMap(), emptyMap())
        calculateRadialLayout(
            localPeerId = localId,
            peerIds = graphModel.nodes.map { it.peerId },
            edges = graphModel.edges.map { LayoutEdgeInput(it.fromPeerId, it.toPeerId) },
            radiusScale = EXPANDED_RADIUS_SCALE,
            peerFootprints = measurements.mapValues { it.value.width / density.density },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            draggingPeerId.value = null
            peerStates.clear()
            deferredLayout.value = null
        }
    }

    val sceneCenterPx by remember(sceneSizePx.value) {
        derivedStateOf { Offset(sceneSizePx.value.x * 0.5f, sceneSizePx.value.y * 0.5f) }
    }
    val pxPerDp = density.density

    // pointerInput(Unit) keeps the first composition's lambda, so everything it reads goes
    // through these refs (a plain read would go stale on the first new emission).
    val currentLayout by rememberUpdatedState(layoutResult)
    val currentMeasurements by rememberUpdatedState(measurements)
    val currentPxPerDp by rememberUpdatedState(pxPerDp)
    val currentGraphModel by rememberUpdatedState(graphModel)
    val currentFocusedPeerId by rememberUpdatedState(focusedPeerId)

    val focusNeighbourhood: Set<String> by remember(graphModel.edges, focusedPeerId) {
        derivedStateOf {
            val focused = focusedPeerId ?: return@derivedStateOf emptySet()
            PresenceFocusPlanner.neighbourKeys(focused, graphModel.edges).toSet() + focused
        }
    }
    val currentFocusNeighbourhood by rememberUpdatedState(focusNeighbourhood)

    // ── Focus mode ────────────────────────────────────────────────────────
    /** @param recenterCamera false for a refresh of an existing focus (keep the user's camera). */
    fun enterFocusMode(peerId: String, recenterCamera: Boolean = true) {
        if (peerId == currentGraphModel.localPeerId) return // this device is never focusable
        if (peerStates[peerId] == null) return
        if (currentFocusedPeerId == null || preFocusTransform.value == null) preFocusTransform.value = transform.value
        onFocusedPeerChange(peerId)

        val nodes = currentMeasurements
        val neighbours = PresenceFocusPlanner.neighbourKeys(peerId, currentGraphModel.edges)
        val focusLayout = calculateRadialLayout(
            localPeerId = peerId,
            peerIds = listOf(peerId) + neighbours,
            edges = currentGraphModel.edges
                .filter { it.fromPeerId == peerId || it.toPeerId == peerId }
                .map { LayoutEdgeInput(it.fromPeerId, it.toPeerId) },
            radiusScale = 1f,
            peerFootprints = nodes.mapValues { it.value.width / currentPxPerDp },
        )
        // Animate the neighbourhood onto the focus orbit; the rest stays in place as context.
        for ((id, point) in focusLayout.positions) {
            val state = peerStates[id] ?: continue
            val target = Offset(point.x * currentPxPerDp, point.y * currentPxPerDp)
            state.target = target
            state.positionJob?.cancel()
            state.positionJob = scope.launch { state.position.animateTo(target, tween(LAYOUT_ANIM_MS, easing = FastOutSlowInEasing)) }
        }
        if (recenterCamera) {
            val maxRadiusDp = focusLayout.ringRadii.values.maxOrNull() ?: 0f
            val maxNodePx = nodes.values.maxOfOrNull { it.width } ?: 0f
            val sizePx = sceneSizePx.value
            val contentW = (maxRadiusDp * 2f * currentPxPerDp) + maxNodePx + (128f * currentPxPerDp)
            val contentH = (maxRadiusDp * 2f * currentPxPerDp) + maxNodePx + (176f * currentPxPerDp)
            val fit = PresenceFocusPlanner.fitZoom(contentW, contentH, sizePx.x.toFloat(), sizePx.y.toFloat())
            transform.value = Transform(offset = Offset.Zero, scale = PresenceFocusPlanner.focusScale(fit, transform.value.scale))
        }
    }

    fun exitFocusMode(restorePositions: Boolean = true) {
        if (currentFocusedPeerId == null) return
        onFocusedPeerChange(null)
        preFocusTransform.value?.let { transform.value = it }
        preFocusTransform.value = null
        if (restorePositions) applyLayoutDiff(scope, peerStates, currentGraphModel, currentLayout, currentPxPerDp)
    }

    /** Zoom out (never in) until every node — every name — is inside the viewport. */
    fun fitCameraToLayout(layout: LayoutResult) {
        val maxRadiusDp = layout.ringRadii.values.maxOrNull() ?: return
        val sizePx = sceneSizePx.value
        if (maxRadiusDp <= 0f || sizePx == IntOffset.Zero) return
        val target = PresenceFocusPlanner.meshFitZoom(
            maxRingRadiusDp = maxRadiusDp,
            maxNodeWidthPx = currentMeasurements.values.maxOfOrNull { it.width } ?: 0f,
            pxPerDp = currentPxPerDp,
            viewWidthPx = sizePx.x.toFloat(),
            viewHeightPx = sizePx.y.toFloat(),
            marginPx = FIT_MARGIN_DP * currentPxPerDp,
        )
        if (target < transform.value.scale) transform.value = transform.value.copy(scale = target)
    }

    /** One layout pass + the focus bookkeeping that travels with it (also run at drag end). */
    fun applyLayoutWithBookkeeping(layout: LayoutResult) {
        val model = currentGraphModel
        val focused = currentFocusedPeerId
        val focusAlive = focused != null && model.nodes.any { it.peerId == focused }
        val skip = if (focusAlive) currentFocusNeighbourhood else emptySet()
        applyLayoutDiff(scope, peerStates, model, layout, currentPxPerDp, skipRepositioning = skip)
        deferredLayout.value = null
        when {
            focused != null && !focusAlive -> exitFocusMode(restorePositions = false)
            focused != null && sceneSizePx.value != IntOffset.Zero -> enterFocusMode(focused, recenterCamera = false)
            else -> Unit
        }
    }

    LaunchedEffect(graphModel.nodes, layoutResult.positions, pxPerDp) {
        if (draggingPeerId.value != null) {
            deferredLayout.value = layoutResult // applied at drag end
            return@LaunchedEffect
        }
        applyLayoutWithBookkeeping(layoutResult)
    }

    // Auto-fit whenever the geometry that decides "does it fit" changes, unless focused or
    // the user has taken the camera.
    LaunchedEffect(layoutResult.ringRadii, measurements, sceneSizePx.value, pxPerDp) {
        if (userAdjustedZoom.value || focusedPeerId != null) return@LaunchedEffect
        fitCameraToLayout(layoutResult)
    }

    // A focused peer that left the mesh: clear focus and restore the camera.
    LaunchedEffect(focusedPeerId, graphModel.nodes) {
        val focused = focusedPeerId ?: return@LaunchedEffect
        if (graphModel.nodes.none { it.peerId == focused }) {
            onFocusedPeerChange(null)
            preFocusTransform.value?.let { transform.value = it }
            preFocusTransform.value = null
        }
    }

    // A focus picked from the search results.
    LaunchedEffect(pendingFocusPeerId, graphModel.nodes, sceneSizePx.value) {
        val pending = pendingFocusPeerId ?: return@LaunchedEffect
        if (graphModel.nodes.none { it.peerId == pending }) { onPendingFocusConsumed(); return@LaunchedEffect }
        if (pending == focusedPeerId) {
            // Re-picking the focused peer toggles focus off (restores camera and positions).
            onPendingFocusConsumed()
            expandedPeerId.value = null
            exitFocusMode()
            return@LaunchedEffect
        }
        if (sceneSizePx.value == IntOffset.Zero) return@LaunchedEffect
        if (peerStates[pending] == null) return@LaunchedEffect
        onPendingFocusConsumed()
        expandedPeerId.value = null
        enterFocusMode(pending)
    }

    // Close the card when what it describes is gone (focus left, peer left the mesh).
    LaunchedEffect(focusedPeerId, graphModel.nodes) {
        val open = expandedPeerId.value ?: return@LaunchedEffect
        if (focusedPeerId == null || graphModel.nodes.none { it.peerId == open }) expandedPeerId.value = null
    }

    BackHandler(enabled = expandedPeerId.value != null) { expandedPeerId.value = null }
    BackHandler(enabled = expandedPeerId.value == null && focusedPeerId != null) { exitFocusMode() }

    val pathPool = remember { mutableMapOf<String, Path>() }
    val cloudPathMeasure = remember { PathMeasure() }
    val dashEffects = rememberDashEffects()
    val cloudCircleSpacingPx = with(density) { 40.dp.toPx() }
    val baseStrokePx = with(density) { 2.dp.toPx() }
    val parallelBaseOffsetPx = with(density) { 10.dp.toPx() }
    val nodeStrokePx = with(density) { 2.dp.toPx() }
    val heroFrameLocalPx = with(density) { 3.dp.toPx() }
    val heroFramePx = with(density) { 2.dp.toPx() }
    val heroGapPx = HERO_GAP_DP * px
    val platePadPx = PLATE_PAD_DP * px

    // Parallel edges between one pair (e.g. Bluetooth + LAN) fan out along the perpendicular.
    val parallelOffsetByEdgeId: Map<String, Float> = remember(graphModel.edges, parallelBaseOffsetPx) {
        buildMap {
            graphModel.edges.groupBy { it.pairKey }.forEach { (_, edges) ->
                val sorted = edges.sortedBy { it.edgeId }
                val count = sorted.size
                sorted.forEachIndexed { index, edge ->
                    put(
                        edge.edgeId,
                        when {
                            count <= 1 -> 0f
                            count == 2 -> if (index == 0) parallelBaseOffsetPx else -parallelBaseOffsetPx
                            else -> parallelBaseOffsetPx - (parallelBaseOffsetPx * 2f / (count - 1) * index)
                        },
                    )
                }
            }
        }
    }
    val edgeColorByEdgeId: Map<String, Color> = remember(graphModel.edges) {
        graphModel.edges.associate { it.edgeId to connectionColor(it.type, it.isCloud) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Bg)
            .clipToBounds()
            .onSizeChanged { size -> sceneSizePx.value = IntOffset(size.width, size.height) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downPosition = firstDown.position
                    if (isPointOnOpenCard(downPosition, expandedPeerId.value, cardSizePx.value, sceneSizePx.value, cardMarginPx)) return@awaitEachGesture
                    val hitPeerId = hitTestPeer(downPosition, currentGraphModel.nodes, peerStates, currentMeasurements, transform.value, sceneCenterPx)
                    var dragStarted = false
                    var isPeerDrag = false
                    var isPanning = false
                    var lastPressedCount = 0
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            // Empty-canvas tap: close the card, or else leave focus. Peer taps
                            // belong to the per-node clickables below.
                            val anyConsumed = event.changes.any { it.isConsumed }
                            if (!dragStarted && hitPeerId == null && !anyConsumed) {
                                if (expandedPeerId.value != null) expandedPeerId.value = null else exitFocusMode()
                            }
                            if (isPeerDrag) {
                                draggingPeerId.value = null
                                deferredLayout.value?.let { applyLayoutWithBookkeeping(it) }
                            }
                            break
                        }
                        if (pressed.size >= 2) {
                            val zoom = event.calculateZoom()
                            if (zoom != 1f) {
                                userAdjustedZoom.value = true
                                transform.value = transform.value.copy(scale = (transform.value.scale * zoom).coerceIn(Transform.MIN_SCALE, Transform.MAX_SCALE))
                                event.changes.forEach { it.consume() }
                            }
                            lastPressedCount = pressed.size
                            continue
                        }
                        // 2→1 pointers: the survivor's previousPosition is stale; skip a frame.
                        val justTransitionedFromPinch = lastPressedCount >= 2
                        lastPressedCount = pressed.size
                        if (justTransitionedFromPinch) continue
                        val change = pressed[0]
                        val delta = change.position - change.previousPosition
                        if (!dragStarted && (change.position - downPosition).getDistance() > viewConfig.touchSlop) {
                            dragStarted = true
                            if (hitPeerId != null) { isPeerDrag = true; draggingPeerId.value = hitPeerId } else isPanning = true
                        }
                        if (dragStarted) {
                            change.consume()
                            if (isPeerDrag) {
                                val state = draggingPeerId.value?.let { peerStates[it] }
                                if (state != null) {
                                    val s = transform.value.scale
                                    val mathDelta = Offset(delta.x / s, -delta.y / s) // canvas is y-down, layout y-up
                                    scope.launch { state.position.snapTo(state.position.value + mathDelta) }
                                }
                            } else if (isPanning) {
                                transform.value = transform.value.copy(offset = transform.value.offset + delta)
                            }
                        }
                    }
                }
            }
            .drawBehind {
                if (sceneSizePx.value.x == 0 || sceneSizePx.value.y == 0) return@drawBehind
                val t = transform.value
                val focused = focusedPeerId
                val edgeAnchors = PresenceFocusPlanner.litEdgeAnchors(focused, searchMatchIds)
                for (edge in graphModel.edges) {
                    val fromState = peerStates[edge.fromPeerId] ?: continue
                    val toState = peerStates[edge.toPeerId] ?: continue
                    val dashEffect = dashEffects[DashKey(edge.type, edge.isCloud)] ?: continue
                    val edgeAlpha = when {
                        edgeAnchors == null -> 1f
                        edge.fromPeerId in edgeAnchors || edge.toPeerId in edgeAnchors -> 1f
                        else -> PresenceFocusPlanner.dimmedEdgeAlpha(focused)
                    }
                    drawPresenceEdge(
                        fromPos = mathToCanvas(fromState.position.value, sceneCenterPx, t),
                        toPos = mathToCanvas(toState.position.value, sceneCenterPx, t),
                        sceneCenter = sceneCenterPx,
                        color = edgeColorByEdgeId[edge.edgeId] ?: Color.Gray,
                        dashEffect = dashEffect,
                        strokeWidthPx = baseStrokePx,
                        alpha = (fromState.alpha.value * toState.alpha.value) * edgeAlpha,
                        isCloud = edge.isCloud,
                        arcOutward = edge.arcOutward,
                        parallelOffsetPx = parallelOffsetByEdgeId[edge.edgeId] ?: 0f,
                        cloudCircleSpacingPx = cloudCircleSpacingPx,
                        zoom = t.scale,
                        path = pathPool.getOrPut(edge.edgeId) { Path() },
                        pathMeasure = cloudPathMeasure,
                    )
                }
                if (pathPool.size > graphModel.edges.size) {
                    pathPool.keys.retainAll(graphModel.edges.mapTo(HashSet()) { it.edgeId })
                }
                val litPeers = PresenceFocusPlanner.litPeerIds(focused, focusNeighbourhood, searchMatchIds)
                val dimAlpha = PresenceFocusPlanner.dimmedPeerAlpha(focused)
                for (node in graphModel.nodes) {
                    val state = peerStates[node.peerId] ?: continue
                    val m = measurements[node.peerId] ?: continue
                    val center = mathToCanvas(state.position.value, sceneCenterPx, t)
                    val isExpanded = node.peerId == expandedPeerId.value
                    val lit = litPeers == null || node.peerId in litPeers
                    val scale = state.scale.value * if (isExpanded) 1.1f else 1f
                    val alpha = state.alpha.value * if (lit || isExpanded) 1f else dimAlpha
                    when (val look = node.look) {
                        is NodeLook.Hero -> drawHeroNode(
                            center = center, m = m, portrait = portraits[look.portraitId], portraitTint = PanelHigh,
                            frameColor = if (node.isLocal) Gold else Muted.copy(alpha = 0.8f),
                            frameWidthPx = if (node.isLocal) heroFrameLocalPx else heroFramePx,
                            panelColor = Panel, plateColor = Bg, textColor = if (node.isLocal) Gold else Ink,
                            tagFill = Gold, tagText = Bg, gapPx = heroGapPx, platePadPx = platePadPx,
                            scale = scale, zoom = t.scale, alpha = alpha,
                        )
                        is NodeLook.Host -> drawPeerPill(center, m, Gold, Color(0xFFB8860B), nodeStrokePx, Bg, scale, t.scale, alpha)
                        is NodeLook.Device ->
                            if (node.isLocal) drawPeerPill(center, m, Panel, Gold, nodeStrokePx, Gold, scale, t.scale, alpha)
                            else drawPeerPill(center, m, RemoteGreen, RemoteGreen, nodeStrokePx, Color.White, scale, t.scale, alpha)
                        NodeLook.Cloud -> drawPeerPill(center, m, CloudColor, CloudColor, nodeStrokePx, Color.White, scale, t.scale, alpha)
                    }
                }
            },
    ) {
        // Per-node tap targets (a11y + taps), positioned over each node's hit box.
        for (node in graphModel.nodes) {
            val state = peerStates[node.peerId] ?: continue
            val m = measurements[node.peerId] ?: continue
            val z = transform.value.scale
            val widthDp = with(density) { (m.width * z).toDp() }
            val heightDp = with(density) { ((m.above + m.below) * z).toDp() }
            Box(
                modifier = Modifier
                    .offset {
                        val c = mathToCanvas(state.position.value, sceneCenterPx, transform.value)
                        val zz = transform.value.scale
                        IntOffset((c.x - m.width * zz * 0.5f).roundToInt(), (c.y - m.above * zz).roundToInt())
                    }
                    .size(widthDp, heightDp)
                    .semantics(mergeDescendants = true) {
                        contentDescription = if (node.isLocal) "${node.displayName}, this device" else node.displayName
                        role = Role.Button
                    }
                    .clickable {
                        when {
                            focusedPeerId != null ->
                                expandedPeerId.value = if (expandedPeerId.value == node.peerId) null else node.peerId
                            node.peerId == graphModel.localPeerId -> Unit // never focusable
                            else -> enterFocusMode(node.peerId)
                        }
                    },
            )
        }

        // Focus banner (top-centre): "Focused on <name>" with an exit button.
        focusedPeerId?.let { focusedId ->
            val focusedName = graphModel.nodes.firstOrNull { it.peerId == focusedId }?.displayName ?: focusedId.take(8)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp, start = 12.dp, end = 12.dp)
                    .pixelPanel(border = Gold.copy(alpha = 0.8f), fill = PanelHigh)
                    .semantics(mergeDescendants = true) { contentDescription = "Focused on $focusedName" }
                    .padding(start = 12.dp),
            ) {
                Text("Focused on ", style = pixel(13.sp, color = Muted))
                Text(focusedName, style = pixel(13.sp, FontWeight.Bold, Gold), modifier = Modifier.weight(1f, fill = false))
                Text(
                    "X", style = pixel(16.sp, FontWeight.Bold, Gold),
                    modifier = Modifier
                        .clickable(role = Role.Button, onClickLabel = "Exit focus") { exitFocusMode() }
                        .semantics { contentDescription = "Exit focus" }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (controlsVisible) ConnectionLegendCard(Modifier.align(Alignment.BottomStart).padding(10.dp))

        // Bottom-right: zoom row (hideable), then the always-visible action row.
        Column(
            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (controlsVisible) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PixelChip("-", "Zoom out") {
                        userAdjustedZoom.value = true
                        transform.value = transform.value.copy(scale = (transform.value.scale - 0.1f).coerceAtLeast(Transform.MIN_SCALE))
                    }
                    Text(
                        "${(transform.value.scale * 100).roundToInt()}%", style = pixel(13.sp, FontWeight.Bold, Ink).copy(textAlign = TextAlign.Center),
                        modifier = Modifier.widthIn(min = 44.dp).semantics { contentDescription = "Zoom level" },
                    )
                    PixelChip("+", "Zoom in") {
                        userAdjustedZoom.value = true
                        transform.value = transform.value.copy(scale = (transform.value.scale + 0.1f).coerceAtMost(Transform.MAX_SCALE))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PixelChip("RESET", "Reset view") {
                    // Hand the camera back to auto-fit and send dragged nodes home.
                    transform.value = Transform.Identity
                    userAdjustedZoom.value = false
                    fitCameraToLayout(layoutResult)
                    for ((_, state) in peerStates) {
                        scope.launch { state.position.animateTo(state.target, tween(LAYOUT_ANIM_MS, easing = FastOutSlowInEasing)) }
                        if (state.scale.value != 1f) scope.launch { state.scale.animateTo(1f, tween(HIGHLIGHT_ANIM_MS, easing = FastOutSlowInEasing)) }
                    }
                }
                PixelChip(if (controlsVisible) "HIDE" else "SHOW", "Toggle controls visibility", color = Muted) { onToggleControlsVisible() }
            }
        }

        // Detail card: screen-space, centred, never part of the layout. Composed last so it
        // sits above the banner and the controls.
        val openNode = expandedPeerId.value?.let { id -> graphModel.nodes.firstOrNull { it.peerId == id } }
        if (openNode != null) {
            Box(
                modifier = Modifier
                    .onSizeChanged { cardSizePx.value = IntOffset(it.width, it.height) }
                    .offset {
                        val measuredNow = cardSizePx.value
                        val p = centreDetailCard(
                            measuredNow.x.toFloat(), measuredNow.y.toFloat(),
                            sceneSizePx.value.x.toFloat(), sceneSizePx.value.y.toFloat(), cardMarginPx,
                        )
                        IntOffset(p.x.roundToInt(), p.y.roundToInt())
                    }
                    .pointerInput(Unit) { detectTapGestures { expandedPeerId.value = null } }
                    .alpha(if (cardSizePx.value == IntOffset.Zero) 0f else 1f),
            ) {
                PeerDetailCard(
                    node = openNode,
                    maxHeightPx = sceneSizePx.value.y - (cardMarginPx * 2f),
                    className = className,
                    onFocusPeer = if (openNode.peerId != focusedPeerId && !openNode.isLocal && !openNode.isCloud) {
                        { expandedPeerId.value = null; enterFocusMode(openNode.peerId) }
                    } else null,
                )
            }
        }

    }
}

/** True when a press landed on the open (centred) detail card; the canvas must ignore it. */
private fun isPointOnOpenCard(point: Offset, openPeerId: String?, cardSizePx: IntOffset, viewportPx: IntOffset, marginPx: Float): Boolean {
    if (openPeerId == null || cardSizePx == IntOffset.Zero) return false
    val placement = centreDetailCard(cardSizePx.x.toFloat(), cardSizePx.y.toFloat(), viewportPx.x.toFloat(), viewportPx.y.toFloat(), marginPx)
    return cardContains(point.x, point.y, placement, cardSizePx.x.toFloat(), cardSizePx.y.toFloat())
}

/** y-up layout coordinates → canvas pixels (camera applied, y flipped). */
private fun mathToCanvas(pos: Offset, sceneCenter: Offset, transform: Transform): Offset =
    Offset(sceneCenter.x + pos.x * transform.scale + transform.offset.x, sceneCenter.y - pos.y * transform.scale + transform.offset.y)

/**
 * Which node is under [point], for the drag gesture. This device is excluded so a drag that
 * starts on it pans the camera instead of pulling the layout's anchor off the origin (taps on
 * it still reach its clickable). Not scaled by the enter animation, to match the tap targets.
 */
private fun hitTestPeer(
    point: Offset, nodes: List<PeerNode>, peerStates: Map<String, PeerAnimState>, measurements: Map<String, NodeMeasurement>,
    transform: Transform, sceneCenterPx: Offset,
): String? {
    for (node in nodes.asReversed()) {
        if (node.isLocal) continue
        val state = peerStates[node.peerId] ?: continue
        val m = measurements[node.peerId] ?: continue
        val c = mathToCanvas(state.position.value, sceneCenterPx, transform)
        val halfW = m.width * transform.scale * 0.5f
        if (point.x in (c.x - halfW)..(c.x + halfW) && point.y in (c.y - m.above * transform.scale)..(c.y + m.below * transform.scale)) return node.peerId
    }
    return null
}

/**
 * Diff the model + layout against the animation map: new peers animate in, existing peers
 * move to their new positions (unless already settled there, or in [skipRepositioning] =
 * the focus orbit), and departed peers animate out and are removed.
 */
private fun applyLayoutDiff(
    scope: CoroutineScope,
    peerStates: SnapshotStateMap<String, PeerAnimState>,
    model: PresenceGraphModel,
    layout: LayoutResult,
    pxPerDp: Float,
    skipRepositioning: Set<String> = emptySet(),
) {
    val desiredIds = model.nodes.map { it.peerId }.toSet()
    for (node in model.nodes) {
        val target = layout.positions[node.peerId]?.let { Offset(it.x * pxPerDp, it.y * pxPerDp) } ?: Offset.Zero
        val existing = peerStates[node.peerId]
        if (existing == null) {
            val state = PeerAnimState(Animatable(Offset.Zero, Offset.VectorConverter), Animatable(0.5f), Animatable(0f), target)
            peerStates[node.peerId] = state
            state.positionJob = scope.launch { state.position.animateTo(target, tween(LAYOUT_ANIM_MS, easing = FastOutSlowInEasing)) }
            state.scaleJob = scope.launch { state.scale.animateTo(1f, tween(ENTER_ANIM_MS, easing = FastOutSlowInEasing)) }
            state.alphaJob = scope.launch { state.alpha.animateTo(1f, tween(ENTER_ANIM_MS, easing = FastOutSlowInEasing)) }
        } else {
            existing.exiting = false
            val settled = existing.target == target && existing.position.value == target
            if (node.peerId !in skipRepositioning && !settled) {
                existing.target = target
                existing.positionJob?.cancel()
                existing.positionJob = scope.launch { existing.position.animateTo(target, tween(LAYOUT_ANIM_MS, easing = FastOutSlowInEasing)) }
            }
            if (existing.scale.value != 1f) {
                existing.scaleJob?.cancel()
                existing.scaleJob = scope.launch { existing.scale.animateTo(1f, tween(HIGHLIGHT_ANIM_MS, easing = FastOutSlowInEasing)) }
            }
            if (existing.alpha.value != 1f) {
                existing.alphaJob?.cancel()
                existing.alphaJob = scope.launch { existing.alpha.animateTo(1f, tween(ENTER_ANIM_MS, easing = FastOutSlowInEasing)) }
            }
        }
    }
    for (id in peerStates.keys.filter { it !in desiredIds }) {
        val state = peerStates[id] ?: continue
        if (state.exiting) continue
        state.exiting = true
        state.scaleJob?.cancel()
        state.scaleJob = scope.launch { state.scale.animateTo(0.5f, tween(EXIT_ANIM_MS, easing = FastOutSlowInEasing)) }
        state.alphaJob?.cancel()
        state.alphaJob = scope.launch { state.alpha.animateTo(0f, tween(EXIT_ANIM_MS, easing = FastOutSlowInEasing)) }
        state.positionJob?.cancel()
        state.positionJob = scope.launch {
            state.position.animateTo(Offset.Zero, tween(EXIT_ANIM_MS, easing = FastOutSlowInEasing))
            if (peerStates[id]?.exiting == true) peerStates.remove(id)
        }
    }
}

/** Bottom-left legend: one swatch (color + dash pattern) per transport. */
@Composable
private fun ConnectionLegendCard(modifier: Modifier = Modifier) {
    Column(modifier.pixelPanel().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Text("CONNECTIONS", style = pixel(11.sp, FontWeight.Bold, Gold))
        LegendRow(LinkType.BLUETOOTH, false, "Bluetooth")
        LegendRow(LinkType.LAN, false, "LAN")
        LegendRow(LinkType.P2P_WIFI, false, "P2P Wi-Fi")
        LegendRow(LinkType.WEBSOCKET, false, "WebSocket")
        LegendRow(LinkType.MULTICAST, false, "Multicast")
        LegendRow(LinkType.WEBSOCKET, true, "Cloud")
    }
}

@Composable
private fun LegendRow(type: LinkType, isCloud: Boolean, label: String) {
    val color = connectionColor(type, isCloud)
    val density = LocalDensity.current
    val dash = remember(density, type, isCloud) {
        val intervals = dashIntervalsDp(type, isCloud)
        PathEffect.dashPathEffect(FloatArray(intervals.size) { i -> with(density) { intervals[i].dp.toPx() } }, 0f)
    }
    Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(width = 32.dp, height = 10.dp)) {
            val y = size.height / 2f
            drawLine(color = color, start = Offset(0f, y), end = Offset(size.width, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash)
            if (isCloud) drawCircle(color = color, radius = 2.dp.toPx(), center = Offset(size.width * 0.5f, y))
        }
        Text(label, style = pixel(11.sp, color = Ink))
    }
}
