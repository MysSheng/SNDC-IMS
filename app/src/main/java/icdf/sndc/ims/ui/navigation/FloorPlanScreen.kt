package icdf.sndc.ims.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.ui.common.LanguageToggle
import icdf.sndc.ims.ui.common.tr

/**
 * 智慧導航系統：樓層平面圖（1F／2F）。
 *
 * 平面圖本體（縮放、平移、樓層切換）見 [FloorPlanView]。
 *
 * 點選房間後由下方彈出面板，提供「查看資產」與「導引」兩個按鈕；「導引」只對辦公室開放（其他區域按鈕停用）。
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
    var floor by rememberSaveable { mutableStateOf(Floor.F1) }
    // 目前選取的房間（高亮＋下方面板）；換樓層時清除
    var selected by remember { mutableStateOf<FloorRoom?>(null) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 地點", "← Locations")) }
            Text(location.displayName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            LanguageToggle()
        }

        FloorPlanView(
            floor = floor,
            onFloorChange = { floor = it; selected = null },
            selected = selected,
            onRoomSelected = { selected = it },
            modifier = Modifier.fillMaxSize(),
        )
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
            // 室內導引只到辦公室（走廊、大廳、樓梯等沒有目的地門口）
            Button(onClick = onNavigate, enabled = room.type == "office", modifier = Modifier.weight(1f)) { Text(tr("導引", "Navigate")) }
        }
    }
}
