package icdf.sndc.ims.ui.navigation

import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.ui.common.LanguageToggle
import icdf.sndc.ims.ui.common.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "FloorPlan"
// 倍率皆相對於「整張圖剛好填滿畫面」的 1x
private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 5f
private const val DEFAULT_SCALE = 2.5f // 進入畫面／切換樓層時的預設倍率

/**
 * 智慧導航系統：樓層平面圖（1F／2F）。
 *
 * 平面圖以向量 Picture 繪製，縮放時在 Canvas 上 translate/scale（不用 graphicsLayer），文字與線條保持清晰。
 * 手勢：雙指縮放（1x 填滿 ～ 5x，預設 2.5x）、拖曳平移（不超出圖面）、雙擊放大到 5x／再雙擊回到 2.5x、單擊選取房間。
 *
 * 點選房間後由下方彈出面板，提供「查看資產」與「導引」兩個按鈕；按鈕的實際功能之後再設計。
 *
 * @param location 目前的地點（顯示在標題）；返回鍵回到地點選擇頁。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloorPlanScreen(
    location: NavLocation,
    onBack: () -> Unit,
    onViewAssets: (floor: Floor, room: FloorRoom) -> Unit = { _, _ -> },
    onNavigate: (floor: Floor, room: FloorRoom) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var floor by rememberSaveable { mutableStateOf(Floor.F1) }
    // 目前選取的房間（高亮＋下方面板）；換樓層時清除
    var selected by remember { mutableStateOf<FloorRoom?>(null) }
    val cache = remember { mutableStateMapOf<Floor, FloorPlanData>() }

    // 背景執行緒讀取 SVG，每層樓只解析一次
    val data by produceState<Result<FloorPlanData>?>(initialValue = cache[floor]?.let { Result.success(it) }, floor) {
        cache[floor]?.let { value = Result.success(it); return@produceState }
        value = null
        value = withContext(Dispatchers.IO) { runCatching { FloorPlanLoader.load(context.applicationContext, floor) } }
            .onSuccess { cache[floor] = it }
            .onFailure { Log.e(TAG, "load ${floor.label} failed", it) }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 地點", "← Locations")) }
            Text(location.displayName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            LanguageToggle()
        }

        Box(Modifier.fillMaxSize()) {
            val result = data
            when {
                result == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                result.isFailure -> Text(
                    // 平面圖不進 Git：新 clone 的專案沒有 assets/maps/ 時，顯示提示而不是當掉
                    if (result.exceptionOrNull() is java.io.FileNotFoundException)
                        tr("找不到平面圖檔案（${floor.assetPath}）。", "Floor plan file not found (${floor.assetPath}).")
                    else tr("無法載入 ${floor.label} 平面圖。", "Could not load the ${floor.label} floor plan."),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
                else -> {
                    val plan = result.getOrThrow()
                    // key：換樓層時重建，縮放／平移／選取一併重設
                    androidx.compose.runtime.key(plan.floor) {
                        FloorPlanCanvas(
                            plan = plan,
                            selected = selected,
                            onSelectedChange = { room ->
                                if (room != null) Log.d(TAG, "tap ${plan.floor.label} ${room.id} (${room.type}) \"${room.name}\"")
                                selected = room
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            FloorSwitcher(
                selected = floor,
                onSelect = { floor = it; selected = null },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            )
        }
    }

    // 房間互動面板：關閉面板即取消選取
    selected?.let { room ->
        ModalBottomSheet(onDismissRequest = { selected = null }) {
            RoomActions(
                floor = floor,
                room = room,
                onViewAssets = { selected = null; onViewAssets(floor, room) },
                onNavigate = { selected = null; onNavigate(floor, room) },
            )
        }
    }
}

/** 下方面板內容：房間名稱、樓層，以及「查看資產」「導引」兩個按鈕。 */
@Composable
private fun RoomActions(floor: Floor, room: FloorRoom, onViewAssets: () -> Unit, onNavigate: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(room.name, style = MaterialTheme.typography.titleLarge)
            Text("${floor.label} · ${room.id}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onViewAssets, modifier = Modifier.weight(1f)) { Text(tr("查看資產", "View assets")) }
            Button(onClick = onNavigate, modifier = Modifier.weight(1f)) { Text(tr("導引", "Navigate")) }
        }
    }
}

/** 可縮放、平移、點選的平面圖畫布。選取狀態由外層管理。 */
@Composable
private fun FloorPlanCanvas(
    plan: FloorPlanData,
    selected: FloorRoom?,
    onSelectedChange: (FloorRoom?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableStateOf(1f) }            // 相對於「填滿畫面」的倍率
    var offset by remember { mutableStateOf(Offset.Zero) } // SVG 原點在畫面上的位置（px）
    val onSelected by rememberUpdatedState(onSelectedChange)

    val primary = MaterialTheme.colorScheme.primary
    val fillPaint = remember(primary) { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = primary.copy(alpha = 0.25f).toArgb() } }
    val strokePaint = remember(primary) { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = primary.toArgb() } }

    fun fitScale(): Float =
        if (viewSize.width == 0 || viewSize.height == 0) 1f
        else minOf(viewSize.width / plan.width, viewSize.height / plan.height)

    /** 限制平移範圍：圖比畫面小時置中，比畫面大時不露出空白。 */
    fun clamp(o: Offset, scale: Float): Offset {
        fun axis(v: Float, content: Float, view: Float) =
            if (content <= view) (view - content) / 2f else v.coerceIn(view - content, 0f)
        return Offset(
            axis(o.x, plan.width * scale, viewSize.width.toFloat()),
            axis(o.y, plan.height * scale, viewSize.height.toFloat()),
        )
    }

    /** 以畫面上某一點為中心縮放到 newZoom。 */
    fun zoomAround(focus: Offset, newZoom: Float, pan: Offset = Offset.Zero) {
        val fit = fitScale()
        val target = newZoom.coerceIn(MIN_SCALE, MAX_SCALE)
        val factor = target / zoom
        zoom = target
        offset = clamp(focus - (focus - offset) * factor + pan, fit * target)
    }

    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { size ->
                viewSize = size
                // 先以 1x 置中，再以畫面中心放大到預設倍率
                zoom = 1f
                offset = clamp(Offset.Zero, fitScale())
                zoomAround(Offset(size.width / 2f, size.height / 2f), DEFAULT_SCALE)
            }
            .pointerInput(plan) {
                detectTransformGestures { centroid, pan, gestureZoom, _ ->
                    zoomAround(centroid, zoom * gestureZoom, pan)
                }
            }
            .pointerInput(plan) {
                detectTapGestures(
                    onDoubleTap = { p -> zoomAround(p, if (zoom < DOUBLE_TAP_SCALE - 0.01f) DOUBLE_TAP_SCALE else DEFAULT_SCALE) },
                    onTap = { p ->
                        // 畫面座標 → SVG 座標（反轉 translate/scale）
                        val scale = fitScale() * zoom
                        val svgX = (p.x - offset.x) / scale
                        val svgY = (p.y - offset.y) / scale
                        // 點到房間 → 選取；點到空白處 → 取消選取
                        onSelected(plan.roomAt(svgX, svgY))
                    },
                )
            },
    ) {
        val scale = fitScale() * zoom
        drawIntoCanvas { canvas ->
            val nc = canvas.nativeCanvas
            nc.save()
            nc.translate(offset.x, offset.y)
            nc.scale(scale, scale)
            nc.drawPicture(plan.picture)
            selected?.let { room ->
                nc.drawRect(room.bounds, fillPaint)
                strokePaint.strokeWidth = 3.dp.toPx() / scale // 邊框粗細固定為螢幕上 3dp
                nc.drawRect(room.bounds, strokePaint)
            }
            nc.restore()
        }
    }
}

/** 右下角的樓層切換（直排 1F／2F，目前樓層以主色標示）。 */
@Composable
private fun FloorSwitcher(selected: Floor, onSelect: (Floor) -> Unit, modifier: Modifier = Modifier) {
    Card(modifier, elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
        Column(Modifier.width(56.dp).padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // 樓層由高到低排列，與實際建築方向一致
            Floor.entries.reversed().forEach { f ->
                val isSelected = f == selected
                Surface(
                    onClick = { if (!isSelected) onSelect(f) },
                    shape = MaterialTheme.shapes.small,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Text(f.label, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}
