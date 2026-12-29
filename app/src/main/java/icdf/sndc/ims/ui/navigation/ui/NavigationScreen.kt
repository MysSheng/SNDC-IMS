package icdf.sndc.ims.ui.navigation.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.TurnSlightLeft
import androidx.compose.material.icons.filled.TurnSlightRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Stairs
import androidx.compose.material.icons.filled.Straight
import androidx.compose.material.icons.filled.UTurnLeft
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.FloorPlanData
import icdf.sndc.ims.ui.navigation.ar.ArNavLayer
import icdf.sndc.ims.ui.navigation.ar.ArScanPrompt
import icdf.sndc.ims.ui.navigation.ar.NavMode
import icdf.sndc.ims.ui.navigation.routing.Direction
import icdf.sndc.ims.ui.navigation.routing.GridPosition
import icdf.sndc.ims.ui.navigation.routing.Instruction
import icdf.sndc.ims.ui.navigation.routing.Maneuver
import icdf.sndc.ims.ui.navigation.routing.floorLabel
import icdf.sndc.ims.ui.navigation.session.IndoorNavViewModel
import icdf.sndc.ims.ui.navigation.session.NavError
import icdf.sndc.ims.ui.navigation.session.NavigationState
import kotlin.math.ceil
import kotlin.math.roundToInt

private val NavGreen = Color(0xFF0B8043)
private val RouteBlue = Color(0xFF1A73E8)
private val RouteBorder = Color(0xFF1557B0)
private val UserBlue = Color(0xFF1A73E8)

private const val CELL_SVG = 20f            // 一格 = 20 SVG 單位
private const val NAV_ZOOM = 3f              // 導航預設倍率（相對於整張圖填滿畫面）
private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 6f
private const val FOLLOW_ANCHOR_Y = 0.55f    // 跟隨時使用者在畫面中的垂直位置（略低於中央，前方視野較多）

/**
 * 室內導航畫面（比照 Google 導航，手機直向）：只讀 [IndoorNavViewModel] 的狀態，不做路線計算。
 *
 * - 平面模式：地圖北朝上固定、鏡頭跟隨使用者；手動拖曳／縮放後暫停跟隨並顯示「回到目前位置」。
 * - AR 模式：背景換成相機畫面，上方指示列、下方小卡、除錯按鈕照舊疊在上面；掃到圖卡前只顯示「請掃描你身邊的圖卡」。
 * - 右上角切換平面／AR（測試期手動切換）。
 */
@Composable
fun NavigationScreen(viewModel: IndoorNavViewModel, onExit: () -> Unit) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val nav = ui.nav
    Box(Modifier.fillMaxSize()) {
        when {
            ui.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            ui.loadError != null || nav == null -> Column(
                Modifier.align(Alignment.Center).safeDrawingPadding().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(ui.loadError ?: tr("無法開始導航。", "Could not start navigation."), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onExit) { Text(tr("返回", "Back")) }
            }
            else -> NavigationContent(
                nav = nav,
                plan = ui.plans[nav.position.floor],
                showDebugPad = ui.simulatedMovement,
                onMove = viewModel::move,
                onFloorChange = viewModel::simulateFloorChange,
                onExit = onExit,
                mode = ui.mode,
                arSelectable = ui.arSupported != false,
                onModeChange = viewModel::setPreferredMode,
                arLocalized = ui.arLocalized,
                notice = ui.arMessage.takeIf { ui.mode == NavMode.FLAT && ui.preferredMode == NavMode.AR },
                arBackground = {
                    ArNavLayer(
                        cameraGranted = ui.cameraGranted,
                        images = ui.arMarkerImages,
                        listener = viewModel,
                        onCameraPermission = viewModel::onCameraPermission,
                        modifier = Modifier.fillMaxSize(),
                    )
                },
                arPrompt = { ArScanPrompt(ui.arStatus, ui.arMessage) },
            )
        }
    }
}

@Composable
private fun NavigationContent(
    nav: NavigationState,
    plan: FloorPlanData?,
    showDebugPad: Boolean,
    onMove: (Direction) -> Unit,
    onFloorChange: (up: Boolean) -> Unit,
    onExit: () -> Unit,
    mode: NavMode,
    arSelectable: Boolean,
    onModeChange: (NavMode) -> Unit,
    arLocalized: Boolean,
    notice: String?,
    arBackground: @Composable () -> Unit,
    arPrompt: @Composable () -> Unit,
) {
    val following = rememberSaveable { mutableStateOf(true) }
    val ar = mode == NavMode.AR
    Box(Modifier.fillMaxSize()) {
        if (ar) {
            arBackground()
        } else if (plan != null) {
            // 換樓層時重建畫布（使用者標記直接跳到新樓層，不做動畫）
            key(nav.position.floor) {
                NavMap(plan = plan, nav = nav, following = following, modifier = Modifier.fillMaxSize())
            }
        }

        // AR 模式掃到圖卡前，還不知道使用者在哪裡：只顯示掃描提示
        if (ar && !arLocalized) Box(Modifier.align(Alignment.Center).padding(24.dp)) { arPrompt() }

        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            if (!ar || arLocalized) InstructionBanner(nav) else Spacer(Modifier.statusBarsPadding())
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ModeToggle(mode, arSelectable, onModeChange)
                Surface(shape = MaterialTheme.shapes.small, tonalElevation = 3.dp, shadowElevation = 2.dp) {
                    Text(
                        floorLabel(nav.position.floor),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            // 想用 AR 但改用平面時的原因（不支援 AR、沒有相機權限）
            if (notice != null) {
                Surface(
                    shape = MaterialTheme.shapes.small, tonalElevation = 3.dp,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp),
                ) {
                    Text(notice, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }

        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                if (showDebugPad) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 站在 S 區時才出現：模擬氣壓變化（上樓 = 氣壓下降）
                        if (nav.canGoUp || nav.canGoDown) DebugFloorButtons(nav.canGoUp, nav.canGoDown, onFloorChange)
                        DebugDirectionPad(onMove)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (!ar && !following.value) {
                    ExtendedFloatingActionButton(
                        onClick = { following.value = true },
                        icon = { Icon(Icons.Filled.MyLocation, contentDescription = null) },
                        text = { Text(tr("回到目前位置", "Re-center")) },
                    )
                }
            }
            TripCard(nav, onExit)
        }
    }
}

/** 右上角的平面／AR 切換（測試期手動；之後可改由手機朝向自動切換，見 NavModeSuggestion）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeToggle(mode: NavMode, arSelectable: Boolean, onModeChange: (NavMode) -> Unit) {
    val options = listOf(NavMode.FLAT to tr("平面", "Map"), NavMode.AR to "AR")
    Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp, shadowElevation = 2.dp) {
        SingleChoiceSegmentedButtonRow {
            options.forEachIndexed { i, (m, label) ->
                SegmentedButton(
                    selected = mode == m,
                    onClick = { onModeChange(m) },
                    enabled = m == NavMode.FLAT || arSelectable,
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
                    label = { Text(label) },
                )
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// 地圖

@Composable
private fun NavMap(plan: FloorPlanData, nav: NavigationState, following: MutableState<Boolean>, modifier: Modifier = Modifier) {
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(NAV_ZOOM) }
    var manualOffset by remember { mutableStateOf(Offset.Zero) }

    // 使用者標記平滑移動（SVG 座標）
    val user = remember { Animatable(svgCenter(nav.position), Offset.VectorConverter) }
    LaunchedEffect(nav.position) { user.animateTo(svgCenter(nav.position), tween(durationMillis = 180)) }

    fun fitScale(): Float =
        if (viewSize.width == 0 || viewSize.height == 0) 1f
        else minOf(viewSize.width / plan.width, viewSize.height / plan.height)

    fun followOffset(scale: Float): Offset =
        Offset(viewSize.width / 2f, viewSize.height * FOLLOW_ANCHOR_Y) - user.value * scale

    fun currentOffset(scale: Float): Offset = if (following.value) followOffset(scale) else manualOffset

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { viewSize = it }
            .pointerInput(plan) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    val scale = fitScale() * zoom
                    if (following.value) {
                        manualOffset = followOffset(scale)
                        following.value = false
                    }
                    val newZoom = (zoom * gestureZoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                    val factor = newZoom / zoom
                    zoom = newZoom
                    manualOffset = centroid - (centroid - manualOffset) * factor + pan
                }
            },
    ) {
        val scale = fitScale() * zoom
        val off = currentOffset(scale)
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(off.x, off.y)
            nc.scale(scale, scale)
            nc.drawPicture(plan.picture)
            nc.restore()
        }
        fun toScreen(svg: Offset) = off + svg * scale
        fun toScreen(p: GridPosition) = toScreen(svgCenter(p))

        val floor = nav.position.floor
        // 路線：藍色粗線（深色外框）
        val segments = nav.remainingSegments.filter { it.floor == floor && it.points.isNotEmpty() }
        for (seg in segments) {
            val path = Path().apply {
                val first = toScreen(seg.points.first())
                moveTo(first.x, first.y)
                seg.points.drop(1).forEach { val p = toScreen(it); lineTo(p.x, p.y) }
            }
            drawPath(path, RouteBorder, style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, RouteBlue, style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // 頭（使用者端）：白色圓圈
        nav.remainingSegments.firstOrNull()?.takeIf { it.floor == floor }?.points?.firstOrNull()?.let { head ->
            val c = toScreen(head)
            drawCircle(Color.White, radius = 5.dp.toPx(), center = c)
            drawCircle(RouteBorder, radius = 5.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
        }
        // 尾（終點端）：外黑、中白、內黑同心圓
        nav.routeEnd?.takeIf { it.floor == floor && !nav.arrived }?.let { end ->
            val c = toScreen(end)
            drawCircle(Color.Black, radius = 9.dp.toPx(), center = c)
            drawCircle(Color.White, radius = 6.5.dp.toPx(), center = c)
            drawCircle(Color.Black, radius = 3.5.dp.toPx(), center = c)
        }
        drawUserMarker(toScreen(user.value), nav.heading)
    }
}

/** 使用者標記：圓形底＋箭頭，箭頭朝向最後一次移動方向（北朝上）。 */
private fun DrawScope.drawUserMarker(center: Offset, heading: Direction) {
    drawCircle(Color.Black.copy(alpha = 0.18f), radius = 15.dp.toPx(), center = center + Offset(0f, 1.dp.toPx()))
    drawCircle(Color.White, radius = 14.dp.toPx(), center = center)
    drawCircle(UserBlue, radius = 11.dp.toPx(), center = center)
    val arrow = Path().apply {
        moveTo(center.x, center.y - 7.dp.toPx())
        lineTo(center.x + 5.5.dp.toPx(), center.y + 5.5.dp.toPx())
        lineTo(center.x, center.y + 2.5.dp.toPx())
        lineTo(center.x - 5.5.dp.toPx(), center.y + 5.5.dp.toPx())
        close()
    }
    rotate(heading.degrees, pivot = center) { drawPath(arrow, Color.White) }
}

private fun svgCenter(p: GridPosition): Offset = Offset(p.x * CELL_SVG + CELL_SVG / 2, p.y * CELL_SVG + CELL_SVG / 2)

// ------------------------------------------------------------------------------------------------
// 上方指示 bar／下方小卡／除錯按鈕

@Composable
private fun InstructionBanner(nav: NavigationState) {
    val next = nav.nextInstruction
    val (icon, primary, secondary) = when {
        nav.error == NavError.NO_DOOR -> Triple(Icons.Filled.WarningAmber,
            tr("找不到「${nav.destination.name}」的門口位置", "No door found for \"${nav.destination.name}\""),
            tr("請確認 rooms_nav.json", "Check rooms_nav.json"))
        nav.error == NavError.NO_ROUTE -> Triple(Icons.Filled.WarningAmber,
            tr("無法規劃路線", "No route found"), tr("請移動到走廊後再試", "Move to a corridor and try again"))
        nav.arrived -> Triple(Icons.Filled.Place, tr("已抵達", "You have arrived"), nav.destination.name)
        // 已在要使用的樓梯 S 區內：等待氣壓判定換樓層
        nav.atStairs && next != null -> Triple(Icons.Filled.Stairs, instructionText(next, nav),
            tr("到達 ${floorLabel(next.toFloor ?: 0)} 後會自動切換樓層", "The map switches when you reach ${floorLabel(next.toFloor ?: 0)}"))
        next?.isStairs == true -> Triple(Icons.Filled.Stairs, tr("前往樓梯，", "Head to the stairs, ") + instructionText(next, nav),
            if (nav.distanceToNextMeters < 1.0) tr("現在", "Now") else tr("${meters(nav.distanceToNextMeters)}後", "In ${meters(nav.distanceToNextMeters)}"))
        next == null -> Triple(Icons.Filled.Straight, tr("直行", "Go straight"), "")
        nav.bannerManeuver == Maneuver.STRAIGHT -> Triple(Icons.Filled.Straight,
            tr("直行 ${meters(nav.distanceToNextMeters)}", "Go straight for ${meters(nav.distanceToNextMeters)}"),
            tr("然後", "Then ") + instructionText(next, nav))
        else -> Triple(maneuverIcon(next.maneuver), instructionText(next, nav),
            if (nav.distanceToNextMeters < 1.0) tr("現在", "Now") else tr("${meters(nav.distanceToNextMeters)}後", "In ${meters(nav.distanceToNextMeters)}"))
    }
    Surface(color = NavGreen, contentColor = Color.White, shadowElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(44.dp))
            Column(Modifier.weight(1f)) {
                Text(primary, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (secondary.isNotEmpty()) Text(secondary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun maneuverIcon(m: Maneuver): ImageVector = when (m) {
    Maneuver.STRAIGHT -> Icons.Filled.Straight
    Maneuver.SLIGHT_LEFT -> Icons.Filled.TurnSlightLeft
    Maneuver.SLIGHT_RIGHT -> Icons.Filled.TurnSlightRight
    Maneuver.LEFT -> Icons.Filled.TurnLeft
    Maneuver.RIGHT -> Icons.Filled.TurnRight
    Maneuver.U_TURN -> Icons.Filled.UTurnLeft
    Maneuver.STAIRS_UP, Maneuver.STAIRS_DOWN -> Icons.Filled.Stairs
    Maneuver.ARRIVE -> Icons.Filled.Place
}

/** 指示文字，例如「右轉，進入走廊」「上樓至 2F」「抵達 辦公室 R03」。 */
private fun instructionText(i: Instruction, nav: NavigationState): String {
    val base = when (i.maneuver) {
        Maneuver.STRAIGHT -> tr("直行", "Go straight")
        Maneuver.SLIGHT_LEFT -> tr("稍向左", "Bear left")
        Maneuver.SLIGHT_RIGHT -> tr("稍向右", "Bear right")
        Maneuver.LEFT -> tr("左轉", "Turn left")
        Maneuver.RIGHT -> tr("右轉", "Turn right")
        Maneuver.U_TURN -> tr("迴轉", "Make a U-turn")
        Maneuver.STAIRS_UP -> tr("上樓至 ${floorLabel(i.toFloor ?: 0)}", "Go upstairs to ${floorLabel(i.toFloor ?: 0)}")
        Maneuver.STAIRS_DOWN -> tr("下樓至 ${floorLabel(i.toFloor ?: 0)}", "Go downstairs to ${floorLabel(i.toFloor ?: 0)}")
        Maneuver.ARRIVE -> tr("抵達 ${nav.destination.name}", "Arrive at ${nav.destination.name}")
    }
    return i.enteringArea?.let { base + tr("，進入$it", ", into $it") } ?: base
}

private fun meters(m: Double): String = tr("${m.roundToInt()} 公尺", "${m.roundToInt()} m")

private fun eta(seconds: Int): String {
    val minutes = ceil(seconds / 60.0).toInt()
    return if (seconds <= 0) tr("0 分鐘", "0 min") else tr("$minutes 分鐘", "$minutes min")
}

@Composable
private fun TripCard(nav: NavigationState, onExit: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 8.dp, shape = MaterialTheme.shapes.large.copy(
        bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp), bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp),
    ), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.navigationBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (nav.arrived) tr("已抵達", "Arrived") else "${eta(nav.etaSeconds)} · ${meters(nav.remainingMeters)}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (nav.arrived) NavGreen else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    tr("前往 ", "To ") + nav.destination.name + "（${floorLabel(nav.destination.floor)}）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(onClick = onExit, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text(tr("結束", "End"))
            }
        }
    }
}

/** 除錯用：站在 S 區時模擬上樓／下樓（改變模擬氣壓；正式版由 NavDebug 關閉）。 */
@Composable
private fun DebugFloorButtons(canGoUp: Boolean, canGoDown: Boolean, onFloorChange: (up: Boolean) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 2.dp, shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)) {
        Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canGoUp) FilledTonalButton(onClick = { onFloorChange(true) }) { Text(tr("上樓", "Up")) }
            if (canGoDown) FilledTonalButton(onClick = { onFloorChange(false) }) { Text(tr("下樓", "Down")) }
        }
    }
}

/** 除錯用：上下左右各移動一格（正式版由 NavDebug 關閉）。 */
@Composable
private fun DebugDirectionPad(onMove: (Direction) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 2.dp, shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)) {
        Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            PadButton(Icons.Filled.KeyboardArrowUp, tr("上", "Up")) { onMove(Direction.N) }
            Row {
                PadButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("左", "Left")) { onMove(Direction.W) }
                Spacer(Modifier.width(44.dp))
                PadButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("右", "Right")) { onMove(Direction.E) }
            }
            PadButton(Icons.Filled.KeyboardArrowDown, tr("下", "Down")) { onMove(Direction.S) }
        }
    }
}

@Composable
private fun PadButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(44.dp)) {
        Icon(icon, contentDescription = label)
    }
}
