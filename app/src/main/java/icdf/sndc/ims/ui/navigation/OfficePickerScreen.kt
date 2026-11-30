package icdf.sndc.ims.ui.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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

/** 存放辦公室選擇只允許點選辦公室（SVG data-type = "office"）。 */
private val OFFICE_TYPES = setOf("office")

/**
 * 批次存放辦公室：在平面圖上點選一間辦公室（外觀與智慧導航相同，但只有辦公室可選）。
 *
 * @param count 要存放的資產筆數（顯示在按鈕上）。
 * @param onPicked 按下「存放到這間」時回傳樓層與房間。
 */
@Composable
fun OfficePickerScreen(
    location: NavLocation,
    count: Int,
    onBack: () -> Unit,
    onPicked: (floor: Floor, room: FloorRoom) -> Unit,
) {
    var floor by rememberSaveable { mutableStateOf(Floor.F1) }
    var selected by remember { mutableStateOf<FloorRoom?>(null) }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 返回", "← Back")) }
            Text(
                tr("選擇辦公室", "Choose an office") + "｜" + location.displayName,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            LanguageToggle()
        }

        FloorPlanView(
            floor = floor,
            onFloorChange = { floor = it; selected = null },
            selected = selected,
            onRoomSelected = { selected = it },
            selectableTypes = OFFICE_TYPES,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )

        // 下方面板：已選的房間與確認按鈕
        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val room = selected
                if (room == null) {
                    Text(tr("點選平面圖上的辦公室", "Tap an office on the floor plan"), style = MaterialTheme.typography.bodyLarge)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(room.name, style = MaterialTheme.typography.titleLarge)
                        Text("${floor.label} · ${room.id}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Button(onClick = { room?.let { onPicked(floor, it) } }, enabled = room != null, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("存放到這間（$count 筆）", "Store here ($count)"))
                }
            }
        }
    }
}
