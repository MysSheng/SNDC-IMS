package icdf.sndc.ims.ui.assets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import icdf.sndc.ims.data.remote.ReviewStatus
import icdf.sndc.ims.ui.common.tr

/** 匯出 ICDF 格式的檔案；照片另外打包成 ZIP。 */
@Composable
fun ExportDialog(d: ExportDraft, state: AssetListUiState, vm: AssetListViewModel) {
    val busy = state.exporting
    AlertDialog(
        onDismissRequest = { if (!busy) vm.cancelExport() },
        title = { Text(tr("匯出", "Export")) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text(tr("匯出哪些資產", "Which assets"), style = MaterialTheme.typography.labelLarge)
                ExportScope.entries.filter { it != ExportScope.SELECTED || state.selected.isNotEmpty() }.forEach { scope ->
                    val text = when (scope) {
                        ExportScope.SELECTED -> tr("已勾選的 ${state.selected.size} 筆", "${state.selected.size} selected")
                        ExportScope.ALL -> tr("全部（包含已報銷）", "All (including written off)")
                        else -> tr("只有「${AssetFormat.reviewLabel(scope.status!!)}」", "Only: ${AssetFormat.reviewLabel(scope.status!!)}")
                    }
                    Choice(text, d.scope == scope, !busy) { vm.setExportScope(scope) }
                }
                Text(tr("格式", "Format"), style = MaterialTheme.typography.labelLarge)
                ExportFormat.entries.forEach { format ->
                    val text = when (format) {
                        ExportFormat.XLSX -> "Excel（.xlsx）"
                        ExportFormat.CSV -> "CSV（.csv）"
                        ExportFormat.PHOTOS -> tr("Excel 加照片（.zip）", "Excel with photos (.zip)")
                    }
                    Choice(text, d.format == format, !busy) { vm.setExportFormat(format) }
                }
                Text(
                    tr("檔案為 ICDF 的 29 欄，不含照片、審核狀態與存放位置。ZIP 內的照片以財產編號命名。", "The file has the 29 ICDF columns, without photos, review status or stored office. Photos in the ZIP are named by asset code."),
                    style = MaterialTheme.typography.bodySmall,
                )
                d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = vm::confirmExport, enabled = !busy) { Text(if (busy) tr("匯出中…", "Exporting…") else tr("匯出", "Export")) }
        },
        dismissButton = { TextButton(onClick = vm::cancelExport, enabled = !busy) { Text(tr("取消", "Cancel")) } },
    )
}

@Composable
private fun Choice(text: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick, enabled = enabled)
        Text(text)
    }
}

/** ICDF 審核通過後一次更新為「使用中」，或永久刪除已報銷的資產；可取消勾選個別資產。 */
@Composable
fun ReviewDialog(d: ReviewDraft, vm: AssetListViewModel) {
    val purge = d.status == ReviewStatus.DISPOSED
    val count = d.includedIds.size
    val label = AssetFormat.reviewLabel(d.status)

    if (d.confirmingPurge) {
        AlertDialog(
            onDismissRequest = { if (!d.working) vm.backFromPurge() },
            title = { Text(tr("永久刪除 $count 筆資產？", "Permanently delete $count assets?")) },
            text = { Text(tr("資產與照片都會刪除，無法復原。請確認 ICDF 已審核通過。", "The assets and their photos are deleted and cannot be restored. Make sure ICDF has approved them.")) },
            confirmButton = {
                TextButton(onClick = vm::confirmReview, enabled = !d.working) {
                    Text(if (d.working) tr("刪除中…", "Deleting…") else tr("永久刪除", "Delete permanently"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = vm::backFromPurge, enabled = !d.working) { Text(tr("返回", "Back")) } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!d.working) vm.cancelReview() },
        title = { Text(if (purge) tr("清除已報銷資產", "Purge written-off assets") else tr("「$label」更新為「使用中」", "$label → In use")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    d.loading -> CircularProgressIndicator()
                    d.items.isEmpty() && d.error == null -> Text(tr("目前沒有「$label」的資產。", "There are no such assets."))
                    d.items.isNotEmpty() -> {
                        Text(tr("ICDF 還沒審核通過的項目請取消勾選。", "Uncheck the items ICDF has not approved yet."))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = count == d.items.size, enabled = !d.working,
                                onCheckedChange = { vm.setAllReviewItems(it) },
                            )
                            Text(tr("全選（$count／${d.items.size}）", "All ($count/${d.items.size})"), style = MaterialTheme.typography.labelLarge)
                        }
                        LazyColumn(Modifier.heightIn(max = 380.dp)) {
                            items(d.items, key = { it.id }) { a ->
                                Row(
                                    Modifier.fillMaxWidth().clickable(enabled = !d.working) { vm.toggleReviewItem(a.id) },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(checked = a.id !in d.excluded, enabled = !d.working, onCheckedChange = { vm.toggleReviewItem(a.id) })
                                    Text("${a.assetCode} ${a.itemName} × ${a.quantity}", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                d.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = if (purge) vm::askPurge else vm::confirmReview, enabled = !d.working && count > 0) {
                Text(when {
                    d.working -> tr("更新中…", "Updating…")
                    purge -> tr("刪除 $count 筆", "Delete $count")
                    else -> tr("更新 $count 筆", "Update $count")
                })
            }
        },
        dismissButton = { TextButton(onClick = vm::cancelReview, enabled = !d.working) { Text(tr("取消", "Cancel")) } },
    )
}
