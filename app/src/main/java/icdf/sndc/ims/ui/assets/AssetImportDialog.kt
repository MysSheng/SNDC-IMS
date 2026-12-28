package icdf.sndc.ims.ui.assets

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import icdf.sndc.ims.data.remote.ImportPreviewDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import icdf.sndc.ims.ui.common.tr

/** 可匯入的檔案類型（部分檔案管理員會把 CSV 標成 text/plain 或 octet-stream）。 */
private val IMPORT_MIME_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel",
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/octet-stream",
)

private const val MAX_IMPORT_BYTES = 10L * 1024 * 1024

/** 匯入 ICDF 資產檔的對話框。 */
@Composable
fun AssetImportDialog(
    viewModel: AssetImportViewModel,
    onDismiss: () -> Unit,
    onImported: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val busy = state.checking || state.confirming

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) { readFile(context, uri) }
                when {
                    loaded == null -> viewModel.fileUnreadable()
                    loaded.second == null -> viewModel.fileTooLarge()
                    else -> viewModel.fileSelected(loaded.first, loaded.second!!)
                }
            }
        }
    }

    fun close() {
        viewModel.reset()
        onDismiss()
    }

    state.result?.let { result ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(tr("匯入完成", "Import complete")) },
            text = {
                Text(tr("新增 ${result.created} 筆、更新 ${result.updated} 筆、移除 ${result.removed} 筆。所有資產皆為「使用中」。", "${result.created} created, ${result.updated} updated, ${result.removed} removed. All assets are now in use."))
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.reset()
                    onImported()
                }) { Text(tr("查看清單", "View list")) }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(tr("匯入 ICDF 資產檔", "Import ICDF asset file")) },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    tr("選擇從 ICDF 系統下載的資產檔（.xlsx、.xls 或 .csv，29 欄）。匯入後會以檔案內容完全覆蓋目前的資產清單。", "Choose the file downloaded from the ICDF system (.xlsx, .xls or .csv, 29 columns). It completely replaces the current asset list."),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(
                    onClick = { picker.launch(IMPORT_MIME_TYPES) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(state.fileName ?: tr("選擇檔案", "Choose file")) }

                if (busy) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.heightIn(max = 20.dp))
                        Text(if (state.checking) tr("檢查中…", "Checking…") else tr("匯入中…", "Importing…"))
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.preview?.let { PreviewSummary(it, state.overwritePending, !busy, viewModel::setOverwritePending) }
            }
        },
        confirmButton = {
            val preview = state.preview
            if (preview?.token != null) {
                TextButton(onClick = viewModel::confirm, enabled = !busy && state.canConfirm) { Text(tr("確認匯入 ${preview.totalRows} 筆", "Import ${preview.totalRows} rows")) }
            } else {
                TextButton(onClick = viewModel::check, enabled = !busy && state.bytes != null) { Text(tr("檢查檔案", "Check file")) }
            }
        },
        dismissButton = { TextButton(onClick = ::close, enabled = !busy) { Text(tr("取消", "Cancel")) } },
    )
}

@Composable
private fun PreviewSummary(p: ImportPreviewDto, overwritePending: Boolean, enabled: Boolean, onOverwriteChange: (Boolean) -> Unit) {
    HorizontalDivider()
    if (p.errorCount > 0) {
        Text(tr("發現 ${p.errorCount} 個問題，整份檔案都不會匯入。請修正後重新選擇檔案：", "Found ${p.errorCount} problems, so nothing will be imported. Fix them and choose the file again:"),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
        p.errors.forEach { e ->
            val where = listOfNotNull(
                e.sheet?.let { "「$it」" },
                e.row?.let { tr("第 $it 列", " row $it") },
                e.assetCode?.let { tr("（$it）", " ($it)") },
            ).joinToString("")
            Text("・" + (if (where.isEmpty()) "" else tr("$where：", "$where: ")) + e.message, style = MaterialTheme.typography.bodySmall)
        }
        if (p.errorCount > p.errors.size) {
            Text(tr("…另有 ${p.errorCount - p.errors.size} 個問題未列出", "…and ${p.errorCount - p.errors.size} more"), style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    Text(tr("檢查通過，共 ${p.totalRows} 筆", "Check passed: ${p.totalRows} rows"), style = MaterialTheme.typography.titleSmall)
    Text(tr("・新增 ${p.createCount} 筆、更新 ${p.updateCount} 筆", "・${p.createCount} new, ${p.updateCount} updated"))
    if (p.removeCount > 0) {
        Text(
            tr("・檔案中沒有的 ${p.removeCount} 筆會從清單移除", "・${p.removeCount} not in the file will be removed") +
                if (p.removeWithPhotos > 0) tr("（其中 ${p.removeWithPhotos} 筆有照片）", " (${p.removeWithPhotos} with photos)") else "",
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (p.newLocations.isNotEmpty()) Text(tr("・將新增放置地點：", "・New locations: ") + p.newLocations.joinToString("、"))
    if (p.newCustodians.isNotEmpty()) Text(tr("・將新增保管人：", "・New custodians: ") + p.newCustodians.joinToString("、"))
    Text(
        tr("財產編號相同的資產會保留照片與存放位置，其他欄位以檔案為準。", "Assets with the same code keep their photos and stored office; everything else comes from the file."),
        style = MaterialTheme.typography.bodySmall,
    )
    if (p.pendingCount > 0) {
        HorizontalDivider()
        Text(
            tr("有 ${p.pendingCount} 筆本地變更尚未更新為「使用中」，匯入後會被檔案內容取代：", "${p.pendingCount} local changes are not approved yet and will be replaced by the file:"),
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall,
        )
        p.pendingChanges.forEach { c ->
            Text("・${AssetFormat.reviewLabel(c.reviewStatus)}　${c.assetCode} ${c.itemName}", style = MaterialTheme.typography.bodySmall)
        }
        if (p.pendingCount > p.pendingChanges.size) {
            Text(tr("…另有 ${p.pendingCount - p.pendingChanges.size} 筆", "…and ${p.pendingCount - p.pendingChanges.size} more"), style = MaterialTheme.typography.bodySmall)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = overwritePending, onCheckedChange = onOverwriteChange, enabled = enabled)
            Text(tr("我確認這些變更可以被覆蓋", "I confirm these changes can be replaced"))
        }
    }
}

/** 以按鈕＋下拉選單選擇一個值。 */
@Composable
fun <T> LabeledDropdown(
    text: String,
    options: List<Pair<T, String>>,
    enabled: Boolean,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text("$text ▾", maxLines = 1)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onSelect(value) })
            }
        }
    }
}

/** 讀取使用者選的檔案：回傳（檔名, 內容）；超過 10 MB 時內容為 null；無法讀取時回傳 null。 */
private fun readFile(context: Context, uri: Uri): Pair<String, ByteArray?>? = runCatching<Pair<String, ByteArray?>?> {
    val resolver = context.contentResolver
    var name = "import.xlsx"
    var size = -1L
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            c.getString(0)?.let { name = it }
            if (!c.isNull(1)) size = c.getLong(1)
        }
    }
    if (size > MAX_IMPORT_BYTES) return@runCatching name to null
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
    if (bytes.size > MAX_IMPORT_BYTES) name to null else name to bytes
}.getOrNull()
