package icdf.sndc.ims.ui.navigation

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.ui.common.LanguageToggle
import icdf.sndc.ims.ui.common.tr

/** 智慧導航系統第一頁：選擇地點，有平面圖的地點才進入平面圖畫面。 */
@Composable
fun LocationSelectScreen(onBack: () -> Unit, onOpenFloorPlan: (NavLocation) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 首頁", "← Home")) }
            Text(tr("智慧導航系統", "Smart Navigation"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            LanguageToggle()
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(tr("選擇地點", "Select a location"), style = MaterialTheme.typography.titleMedium)
            NavLocation.entries.forEach { location ->
                Card(
                    onClick = {
                        if (location.hasFloorPlan) onOpenFloorPlan(location)
                        else Toast.makeText(context, tr("此地點尚未提供平面圖", "No floor plan for this location yet"), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(location.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (location.hasFloorPlan) tr("平面圖：1F／2F", "Floor plans: 1F / 2F") else tr("尚未提供平面圖", "No floor plan yet"),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (location.hasFloorPlan) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
