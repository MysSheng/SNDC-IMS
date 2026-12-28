package icdf.sndc.ims.ui.assets

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import icdf.sndc.ims.ui.agent.AgentAvatar
import icdf.sndc.ims.ui.agent.AgentChatDialog
import icdf.sndc.ims.ui.agent.AgentChatViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.HorizontalDivider
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ReviewStatus
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.rememberCoroutineScope
import icdf.sndc.ims.data.remote.AssetDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import icdf.sndc.ims.ui.common.LanguageToggle
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.data.remote.RefDto
import icdf.sndc.ims.ui.navigation.label

/** 存放辦公室篩選選單中「尚未存放」的代表值。 */
private const val NO_OFFICE_ID = "__no_office__"

private val REVIEW_STATUSES = listOf(ReviewStatus.NEW, ReviewStatus.IN_USE, ReviewStatus.MODIFIED, ReviewStatus.DISPOSED)

/** 系統的「儲存」畫面；檔案類型依匯出的檔案而定（Excel、CSV 或 ZIP）。 */
private class SaveFile : ActivityResultContract<AssetRepository.ExportedFile, Uri?>() {
    override fun createIntent(context: Context, input: AssetRepository.ExportedFile): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType)
            .putExtra(Intent.EXTRA_TITLE, input.fileName)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

/** 智慧辦公室管理系統主畫面：搜尋、清單、CRUD 選單（規格書第 8.3、8.4 節）。 */
@Composable
fun SmartOfficeScreen(
    viewModel: AssetListViewModel,
    agentViewModel: AgentChatViewModel,
    importViewModel: AssetImportViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onEdit: (String) -> Unit,
    /** 開啟平面圖選擇存放辦公室：地點 ID、已選資產筆數。 */
    onPickOffice: (siteId: String, count: Int) -> Unit = { _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var crudMenu by remember { mutableStateOf(false) }
    var showFilters by remember { mutableStateOf(false) }
    var filterPicker by remember { mutableStateOf<String?>(null) }
    var showAgent by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    val agentState by agentViewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    // 匯出：伺服器產生檔案後，讓使用者選擇存檔位置（Android 系統的「儲存」畫面）
    val saveLauncher = rememberLauncherForActivityResult(SaveFile()) { uri ->
        val file = viewModel.state.value.pendingExport
        if (uri == null || file == null) {
            viewModel.exportHandled(saved = false)
        } else {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out -> file.file.inputStream().use { it.copyTo(out) } } != null
                    }.getOrDefault(false)
                }
                viewModel.exportHandled(saved = ok, error = if (ok) null else tr("無法寫入檔案，請換一個位置再試一次", "Could not save the file. Please choose another location."))
            }
        }
    }
    LaunchedEffect(state.pendingExport) {
        state.pendingExport?.let { saveLauncher.launch(it) }
    }

    // AI 助理完成修改／刪除後，重新載入清單
    LaunchedEffect(agentState.dataVersion) {
        if (agentState.dataVersion > 0) viewModel.refresh()
    }

    // 每次回到此畫面（例如新增、修改後返回）都重新載入，確保顯示資料庫中的最新內容
    LaunchedEffect(Unit) {
        viewModel.refresh()
        viewModel.loadOptions()
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.messageShown()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 首頁", "← Home")) }
            Text(tr("智慧辦公室管理系統", "Smart Office"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            LanguageToggle()
            if (viewModel.isAdmin) Box {
                Button(onClick = { crudMenu = true }) { Text(tr("管理", "Manage")) }
                DropdownMenu(expanded = crudMenu, onDismissRequest = { crudMenu = false }) {
                    DropdownMenuItem(text = { Text(tr("新增資產", "Create asset")) }, onClick = { crudMenu = false; onCreate() })
                    DropdownMenuItem(text = { Text(tr("修改資產", "Edit asset")) }, onClick = { crudMenu = false; viewModel.setMode(PickMode.EDIT) })
                    DropdownMenuItem(text = { Text(tr("刪除新增的資產", "Delete a new asset")) }, onClick = { crudMenu = false; viewModel.setMode(PickMode.DELETE) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(tr("匯入 ICDF 資產檔", "Import ICDF file")) }, onClick = { crudMenu = false; showImport = true })
                    DropdownMenuItem(text = { Text(tr("匯出", "Export")) }, onClick = { crudMenu = false; viewModel.startExport() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(tr("新增 → 使用中", "New → In use")) }, onClick = { crudMenu = false; viewModel.startReview(ReviewStatus.NEW) })
                    DropdownMenuItem(text = { Text(tr("已修改 → 使用中", "Modified → In use")) }, onClick = { crudMenu = false; viewModel.startReview(ReviewStatus.MODIFIED) })
                    DropdownMenuItem(text = { Text(tr("清除已報銷資產", "Purge written-off assets")) }, onClick = { crudMenu = false; viewModel.startReview(ReviewStatus.DISPOSED) })
                }
            }
        }

        // 審核狀態
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = state.reviewStatus == null, onClick = { viewModel.setReviewStatus(null) }, label = { Text(tr("全部", "All")) })
            REVIEW_STATUSES.forEach { status ->
                FilterChip(
                    selected = state.reviewStatus == status,
                    onClick = { viewModel.setReviewStatus(status) },
                    label = { Text(AssetFormat.reviewLabel(status) + (state.reviewCounts[status]?.let { " $it" } ?: "")) },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.keyword,
                onValueChange = viewModel::onKeywordChange,
                label = { Text(tr("搜尋名稱、編號或規格", "Search name, code or spec")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { viewModel.refresh() }),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = viewModel::refresh) { Text(tr("搜尋", "Search")) }
        }

        val activeCount = listOf(
            state.location != null, state.custodian != null, state.expiry != ExpiryFilter.ALL,
            state.office != null || state.noOffice,
        ).count { it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { showFilters = !showFilters }) {
                Text((if (showFilters) "▴ " else "▾ ") + tr("篩選條件", "Filters") + if (activeCount > 0) tr("（$activeCount）", " ($activeCount)") else "")
            }
            if (state.hasFilters) {
                TextButton(onClick = viewModel::clearFilters) { Text(tr("清除全部條件", "Clear all")) }
            }
        }
        state.agentExtraLabel?.let { label ->
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.small) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("小管家設定的條件：$label", "Set by assistant: $label"), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = viewModel::clearFilters) { Text(tr("清除", "Clear")) }
                }
            }
        }
        if (showFilters) {
            FilterPanel(
                state = state,
                onPickLocation = { filterPicker = "location" },
                onPickCustodian = if (viewModel.isAdmin) { { filterPicker = "custodian" } } else null,
                onPickOffice = { filterPicker = "office" },
                onExpiry = viewModel::setExpiry,
            )
        }

        if (state.mode != PickMode.VIEW) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.mode == PickMode.EDIT) tr("請點選要修改的資產", "Tap the asset to edit") else tr("請點選要刪除的資產（只限「新增」）", "Tap the new asset to delete"),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.setMode(PickMode.VIEW) }) { Text(tr("取消", "Cancel")) }
                }
            }
        }

        if (state.selected.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.small) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("已選 ${state.selected.size} 筆", "${state.selected.size} selected"))
                    TextButton(onClick = viewModel::selectAllLoaded) { Text(tr("全選", "Select all")) }
                    TextButton(onClick = viewModel::clearSelection) { Text(tr("清除", "Clear")) }
                    TextButton(onClick = viewModel::startStoreOffice) { Text(tr("存放位置", "Stored in")) }
                    TextButton(onClick = viewModel::startWriteOff) { Text(tr("報銷", "Write off")) }
                    TextButton(onClick = viewModel::startExport) { Text(tr("匯出", "Export")) }
                }
            }
        }

        Text(
            tr("共 ${state.totalItems} 筆紀錄", "${state.totalItems} records"),
            style = MaterialTheme.typography.bodyMedium,
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.items.isEmpty() ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.items.isEmpty() ->
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::refresh) { Text(tr("重試", "Retry")) }
                    }
                state.items.isEmpty() ->
                    Text(
                        if (!state.hasFilters) tr("目前沒有資產紀錄。管理者可從右上角「管理」匯入 ICDF 資產檔。", "No assets yet. An admin can import the ICDF file from Manage.") else tr("找不到符合條件的資產。", "No assets match these filters."),
                        modifier = Modifier.align(Alignment.Center),
                    )
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 96.dp),   // 避免最後一筆被小管家按鈕擋住
                ) {
                    if (state.error != null) {
                        item { Text(state.error!!, color = MaterialTheme.colorScheme.error) }
                    }
                    items(state.items, key = { it.id }) { asset ->
                        AssetCard(
                            asset = asset,
                            checked = if (viewModel.isAdmin) asset.id in state.selected else null,
                            onCheckedChange = { viewModel.toggleSelected(asset) },
                        ) {
                            when (state.mode) {
                                PickMode.VIEW -> onOpen(asset.id)
                                PickMode.EDIT -> if (viewModel.canEdit(asset)) { viewModel.setMode(PickMode.VIEW); onEdit(asset.id) }
                                PickMode.DELETE -> viewModel.requestDelete(asset)
                            }
                        }
                    }
                    if (state.hasMore) {
                        item {
                            TextButton(onClick = viewModel::loadMore, enabled = !state.loadingMore, modifier = Modifier.fillMaxWidth()) {
                                Text(if (state.loadingMore) tr("載入中…", "Loading…") else tr("載入更多", "Load more"))
                            }
                        }
                    }
                }
            }
        }
    }

    // 小管家（AI 助理）按鈕
    Surface(
        onClick = { showAgent = true },
        shape = CircleShape,
        shadowElevation = 6.dp,
        modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(20.dp),
    ) {
        AgentAvatar(60)
    }
    }

    state.writeOff?.let { WriteOffDialog(it, viewModel) }
    state.unsavedWriteOff?.let { UnsavedWriteOffDialog(onSave = viewModel::retrySaveWriteOff, onDiscard = viewModel::discardWriteOffFile) }
    state.exportDraft?.let { ExportDialog(it, state, viewModel) }
    state.review?.let { ReviewDialog(it, viewModel) }

    state.storeOffice?.let { draft ->
        StoreOfficeDialog(
            draft = draft,
            selectedCount = state.selected.size,
            viewModel = viewModel,
            onPickOffice = { siteId -> onPickOffice(siteId, state.selected.size) },
        )
    }

    if (showImport) {
        AssetImportDialog(
            viewModel = importViewModel,
            onDismiss = { showImport = false },
            onImported = {
                showImport = false
                viewModel.onImported()
            },
        )
    }

    if (showAgent) {
        AgentChatDialog(
            viewModel = agentViewModel,
            onDismiss = { showAgent = false },
            onOpenAsset = { id -> showAgent = false; onOpen(id) },
            onShowInList = { f -> showAgent = false; viewModel.applyAgentFilters(f) },
        )
    }

    when (filterPicker) {
        "location" -> FilterPickerDialog(tr("依放置地點篩選", "Filter by location"), state.locationOptions, state.location,
            onSelect = { viewModel.setLocation(it); filterPicker = null }, onDismiss = { filterPicker = null })
        "custodian" -> FilterPickerDialog(tr("依保管人篩選", "Filter by custodian"), state.custodianOptions, state.custodian,
            onSelect = { viewModel.setCustodian(it); filterPicker = null }, onDismiss = { filterPicker = null })
        "office" -> {
            // 第一項「全部」由 FilterPickerDialog 提供；第二項為「尚未存放」
            val noOffice = RefDto(NO_OFFICE_ID, tr("尚未存放", "Not stored yet"))
            FilterPickerDialog(
                tr("依存放位置篩選", "Filter by stored office"),
                listOf(noOffice) + state.officeOptions.map { RefDto(it.id, it.label()) },
                if (state.noOffice) noOffice else state.office,
                onSelect = {
                    if (it?.id == NO_OFFICE_ID) viewModel.setOfficeFilter(null, noOffice = true)
                    else viewModel.setOfficeFilter(it, noOffice = false)
                    filterPicker = null
                },
                onDismiss = { filterPicker = null },
            )
        }
    }

    state.pendingDelete?.let { target ->
        DeleteConfirmDialog(target, state.deleting, onConfirm = viewModel::confirmDelete, onDismiss = viewModel::dismissDelete)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterPanel(
    state: AssetListUiState,
    onPickLocation: () -> Unit,
    /** null：免登入檢視不提供保管人篩選。 */
    onPickCustodian: (() -> Unit)?,
    onPickOffice: () -> Unit,
    onExpiry: (ExpiryFilter) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickLocation, modifier = Modifier.weight(1f)) {
                    Text(tr("放置地點：", "Location: ") + (state.location?.name ?: tr("全部", "All")), maxLines = 1)
                }
                if (onPickCustodian != null) OutlinedButton(onClick = onPickCustodian, modifier = Modifier.weight(1f)) {
                    Text(tr("保管人：", "Custodian: ") + (state.custodian?.name ?: tr("全部", "All")), maxLines = 1)
                }
            }
            OutlinedButton(onClick = onPickOffice, modifier = Modifier.fillMaxWidth()) {
                Text(
                    tr("存放位置：", "Stored in: ") + when {
                        state.noOffice -> tr("尚未存放", "Not stored yet")
                        state.office != null -> state.office.name
                        else -> tr("全部", "All")
                    },
                    maxLines = 1,
                )
            }
            Text(tr("使用年限", "Useful life"), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ExpiryFilter.entries.forEach { f ->
                    FilterChip(selected = state.expiry == f, onClick = { onExpiry(f) }, label = { Text(f.label) })
                }
            }
        }
    }
}

@Composable
private fun ReviewBadge(status: String) {
    val color = when (status) {
        ReviewStatus.NEW -> MaterialTheme.colorScheme.primary
        ReviewStatus.MODIFIED -> MaterialTheme.colorScheme.tertiary
        ReviewStatus.DISPOSED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(AssetFormat.reviewLabel(status), color = color, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun ExpiryBadge(status: String?) {
    val (text, color) = when (status) {
        "EXPIRED" -> tr("已過使用年限", "Past useful life") to MaterialTheme.colorScheme.error
        "EXPIRING_SOON" -> tr("90 天內到期", "Expires within 90 days") to MaterialTheme.colorScheme.tertiary
        else -> return
    }
    Text(text, color = color, style = MaterialTheme.typography.labelLarge)
}

/**
 * 資產卡片；左上角的方框用來勾選要匯出的資產（點方框只勾選，點卡片其他地方才開啟）。
 * checked 為 null 時不顯示方框（例如辦公室資產清單）。
 */
@Composable
internal fun AssetCard(asset: AssetDto, checked: Boolean?, onCheckedChange: (Boolean) -> Unit, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = if (checked == null) 12.dp else 0.dp, top = 4.dp, end = 12.dp, bottom = 12.dp)) {
        if (checked != null) Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(asset.itemName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("× ${asset.quantity}" + (asset.unit?.let { " $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
            }
            Text(tr("編號：${asset.assetCode}", "Code: ${asset.assetCode}"), style = MaterialTheme.typography.bodyMedium)
            if (!asset.specification.isNullOrBlank()) {
                Text(asset.specification, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            Text(
                // 免登入檢視收不到保管人
                (asset.manager?.let { tr("保管人：", "Custodian: ") + it.name + "　" } ?: "") + tr("放置地點：", "Location: ") + (asset.location?.name ?: "—"),
                style = MaterialTheme.typography.bodyMedium,
            )
            asset.office?.let { Text(tr("存放位置：", "Stored in: ") + it.label(), style = MaterialTheme.typography.bodySmall) }
            ReviewBadge(asset.reviewStatus)
            ExpiryBadge(asset.expiryStatus)
            if (asset.expectedExpiryDate != null) {
                Text(tr("預計到期：${asset.expectedExpiryDate}", "Expires: ${asset.expectedExpiryDate}"), style = MaterialTheme.typography.bodySmall)
            }
        }
        }
    }
}

@Composable
fun DeleteConfirmDialog(asset: AssetDto, deleting: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text(tr("確認刪除", "Confirm delete")) },
        text = { Text(tr("確定要刪除「${asset.itemName}」（編號 ${asset.assetCode}，數量 ${asset.quantity}）嗎？\n刪除後將不再出現在清單與統計中。", "Delete \"${asset.itemName}\" (code ${asset.assetCode}, quantity ${asset.quantity})?\nIt will no longer appear in lists or totals.")) },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !deleting) {
                Text(if (deleting) tr("刪除中…", "Deleting…") else tr("刪除", "Delete"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !deleting) { Text(tr("取消", "Cancel")) } },
    )
}
