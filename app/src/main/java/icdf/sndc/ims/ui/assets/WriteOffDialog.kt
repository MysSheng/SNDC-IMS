package icdf.sndc.ims.ui.assets

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.data.remote.ReviewStatus
import icdf.sndc.ims.ui.common.tr

/** 報銷：填寫報廢原因（一筆有多個物品時另選要報銷幾個），確認後資產改為「已報銷」並產生報銷清單。 */
@Composable
fun WriteOffDialog(d: WriteOffDraft, vm: AssetListViewModel) {
    val enabled = !d.working
    AlertDialog(
        onDismissRequest = {},
        title = { Text(tr("報銷（${d.rows.size} 筆）", "Write off (${d.rows.size} assets)")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (d.excluded.isNotEmpty()) item {
                    Text(
                        tr("以下 ${d.excluded.size} 筆不能報銷，已略過：", "These ${d.excluded.size} assets cannot be written off and are skipped:") +
                            d.excluded.joinToString("") { a ->
                                "\n・${a.assetCode} ${a.itemName}" + if (a.reviewStatus == ReviewStatus.NEW) tr("（新增，請直接刪除）", " (new; delete it instead)") else tr("（已報銷）", " (already written off)")
                            },
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (d.rows.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = d.title, onValueChange = vm::setWriteOffTitle,
                                label = { Text(tr("清單標題", "List title")) },
                                isError = d.title.isBlank(), enabled = enabled, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = d.batchReason, onValueChange = vm::setWriteOffBatchReason,
                                label = { Text(tr("共用的報廢原因", "Reason for all")) },
                                enabled = enabled, modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(onClick = vm::applyWriteOffReason, enabled = enabled && d.batchReason.isNotBlank()) {
                                Text(tr("套用到全部", "Apply to all"))
                            }
                        }
                    }
                    items(d.rows, key = { it.id }) { r ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            HorizontalDivider()
                            Text("${r.assetCode} ${r.itemName}", style = MaterialTheme.typography.titleSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (r.available > 1) OutlinedTextField(
                                    value = r.quantity, onValueChange = { vm.setWriteOffQuantity(r.id, it) },
                                    label = { Text(tr("報銷幾個", "How many")) },
                                    supportingText = { Text(tr("共 ${r.available}", "of ${r.available}")) },
                                    isError = !r.quantityValid, enabled = enabled, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.width(112.dp),
                                )
                                OutlinedTextField(
                                    value = r.reason, onValueChange = { vm.setWriteOffReason(r.id, it) },
                                    label = { Text(tr("報廢原因 *", "Reason *")) },
                                    isError = r.reason.isBlank(), enabled = enabled, modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            tr("確認後這些資產會改為「已報銷」，並產生報銷清單供您存檔，一個物品列一列。只報銷其中幾個時，剩下的數量維持原狀。需要時可在資產詳情頁撤回。",
                                "These assets become written off and a list is created for you to save, one row per item. If you write off part of a quantity, the rest stays as is. You can withdraw it on the asset page."),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                d.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            }
        },
        confirmButton = {
            TextButton(onClick = vm::confirmWriteOff, enabled = enabled && d.valid) {
                Text(if (d.working) tr("處理中…", "Working…") else tr("確認報銷", "Write off"))
            }
        },
        dismissButton = { TextButton(onClick = vm::cancelWriteOff, enabled = enabled) { Text(tr("取消", "Cancel")) } },
    )
}

/** 資產已報銷但沒有選擇存檔位置時的提醒。 */
@Composable
fun UnsavedWriteOffDialog(onSave: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(tr("報銷清單還沒存檔", "The write-off list is not saved")) },
        text = { Text(tr("資產已改為「已報銷」。不存檔的話，要先撤回報銷才能重新產生清單。", "The assets are already written off. Without saving, you must withdraw the write-off to create the list again.")) },
        confirmButton = { TextButton(onClick = onSave) { Text(tr("選擇存檔位置", "Choose location")) } },
        dismissButton = { TextButton(onClick = onDiscard) { Text(tr("不存檔", "Do not save")) } },
    )
}
