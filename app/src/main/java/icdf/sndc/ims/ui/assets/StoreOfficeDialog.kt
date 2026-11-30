package icdf.sndc.ims.ui.assets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.NavLocation

/**
 * 批次存放辦公室：先選地點（只有有平面圖的地點可選），再到平面圖上點選辦公室；也可以改為清除存放辦公室。
 * 有資產目前在其他辦公室時，按確定後會先顯示移動確認頁。
 *
 * @param onPickOffice 開啟平面圖選擇辦公室（參數為 NavLocation.id）；選好的房間會由 SavedStateHandle 傳回。
 */
@Composable
fun StoreOfficeDialog(
    draft: StoreOfficeDraft,
    selectedCount: Int,
    viewModel: AssetListViewModel,
    onPickOffice: (siteId: String) -> Unit,
) {
    val moves = draft.moves
    if (moves != null) {
        MoveConfirmDialog(draft, moves, viewModel)
        return
    }
    AlertDialog(
        onDismissRequest = { if (!draft.saving) viewModel.cancelStoreOffice() },
        title = { Text(tr("存放辦公室（$selectedCount 筆）", "Store in office ($selectedCount)")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("地點", "Location"), style = MaterialTheme.typography.labelLarge)
                    SiteDropdown(selected = draft.site, enabled = !draft.clear && !draft.saving, onSelect = viewModel::setStoreSite)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("辦公室", "Office"), style = MaterialTheme.typography.labelLarge)
                    OutlinedButton(
                        onClick = { onPickOffice(draft.site.id) },
                        enabled = !draft.clear && !draft.saving && draft.site.hasFloorPlan,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            draft.office?.label() ?: tr("點選以在平面圖上選擇", "Tap to choose on the floor plan"),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !draft.saving) { viewModel.setStoreClear(!draft.clear) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = draft.clear, onCheckedChange = { viewModel.setStoreClear(it) }, enabled = !draft.saving)
                    Text(tr("清除存放辦公室", "Clear the stored office"))
                }
                if (draft.clear) {
                    Text(
                        tr("所選資產將不再屬於任何辦公室（尚未存放）。", "The selected assets will no longer belong to any office."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = viewModel::submitStoreOffice,
                enabled = !draft.saving && (draft.clear || draft.office != null),
            ) { Text(if (draft.saving) tr("處理中…", "Saving…") else tr("確定", "OK")) }
        },
        dismissButton = {
            TextButton(onClick = viewModel::cancelStoreOffice, enabled = !draft.saving) { Text(tr("取消", "Cancel")) }
        },
    )
}

/** 地點下拉選單：列出所有地點，沒有平面圖的地點不能選。 */
@Composable
private fun SiteDropdown(selected: NavLocation, enabled: Boolean, onSelect: (NavLocation) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("${selected.displayName} ▾", maxLines = 1, modifier = Modifier.fillMaxWidth())
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            NavLocation.entries.forEach { site ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(site.displayName)
                            if (!site.hasFloorPlan) {
                                Text(tr("尚未提供平面圖", "No floor plan yet"), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    enabled = site.hasFloorPlan,
                    onClick = { open = false; onSelect(site) },
                )
            }
        }
    }
}

/** 移動確認頁：列出目前在其他辦公室的資產（原辦公室 → 新辦公室），確認後才寫入。 */
@Composable
private fun MoveConfirmDialog(draft: StoreOfficeDraft, moves: List<OfficeMove>, viewModel: AssetListViewModel) {
    AlertDialog(
        onDismissRequest = { if (!draft.saving) viewModel.backFromStoreConfirm() },
        title = { Text(if (draft.clear) tr("確認清除", "Confirm clearing") else tr("確認移動", "Confirm move")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (draft.clear) tr("以下 ${moves.size} 筆資產目前存放在辦公室，確定要清除嗎？", "These ${moves.size} assets are currently stored in an office. Clear them?")
                    else tr("以下 ${moves.size} 筆資產目前存放在其他辦公室，確定要移過來嗎？", "These ${moves.size} assets are currently stored in another office. Move them?"),
                )
                LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(moves, key = { it.assetCode }) { m ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("${m.assetCode}　${m.itemName}", style = MaterialTheme.typography.bodyMedium)
                            Text("${m.from} → ${m.to}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = viewModel::confirmStoreOffice, enabled = !draft.saving) {
                Text(
                    if (draft.saving) tr("處理中…", "Saving…")
                    else if (draft.clear) tr("確認清除", "Clear") else tr("確認移動", "Move"),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::backFromStoreConfirm, enabled = !draft.saving) { Text(tr("返回", "Back")) }
        },
    )
}
