package icdf.sndc.ims.ui.assets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.AgentFiltersDto
import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.data.remote.OfficeDto
import icdf.sndc.ims.data.remote.OfficeTargetDto
import icdf.sndc.ims.data.remote.ExportRequestDto
import icdf.sndc.ims.data.remote.RefDto
import icdf.sndc.ims.data.remote.ReviewStatus
import icdf.sndc.ims.data.remote.WriteOffItemDto
import icdf.sndc.ims.ui.common.AppPrefs
import icdf.sndc.ims.ui.common.toUserMessage
import icdf.sndc.ims.ui.common.tr
import icdf.sndc.ims.ui.navigation.NavLocation
import icdf.sndc.ims.ui.navigation.label
import icdf.sndc.ims.ui.navigation.officeLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 點選清單項目時要做的事：一般為查看；由 CRUD 選單選「修改」「刪除」時改為直接修改或刪除。 */
enum class PickMode { VIEW, EDIT, DELETE }

/** 使用年限篩選；apiValue 對應後端 expiryStatus 參數。 */
enum class ExpiryFilter(private val zh: String, private val en: String, val apiValue: String?) {
    ALL("全部", "All", null),
    EXPIRED("已過使用年限", "Past useful life", "EXPIRED"),
    EXPIRING_SOON("90 天內到期", "Expires within 90 days", "EXPIRING_SOON"),
    VALID("使用年限內", "Within useful life", "VALID"),
    ;

    val label: String get() = tr(zh, en)
}

data class AssetListUiState(
    val keyword: String = "",
    val location: RefDto? = null,
    val custodian: RefDto? = null,
    val expiry: ExpiryFilter = ExpiryFilter.ALL,
    /** 存放辦公室篩選：office 為選定的辦公室；noOffice 為「尚未存放」。兩者皆無代表全部。 */
    val office: RefDto? = null,
    val noOffice: Boolean = false,
    val officeOptions: List<OfficeDto> = emptyList(),
    /** 審核狀態篩選；null 代表全部。 */
    val reviewStatus: String? = null,
    /** 每種審核狀態的筆數（不受其他篩選條件影響）。 */
    val reviewCounts: Map<String, Long> = emptyMap(),
    val locationOptions: List<RefDto> = emptyList(),
    val custodianOptions: List<RefDto> = emptyList(),
    /** AI 助理設定、清單畫面沒有對應按鈕的其他條件（名稱、日期範圍等）。 */
    val agentExtra: AssetRepository.Filters? = null,
    val agentExtraLabel: String? = null,
    val items: List<AssetDto> = emptyList(),
    val totalItems: Long = 0,
    val page: Int = 0,
    val totalPages: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val mode: PickMode = PickMode.VIEW,
    val pendingDelete: AssetDto? = null,
    val deleting: Boolean = false,
    val message: String? = null,
    /** 勾選要匯出的資產 ID（換搜尋條件時保留，可跨頁、跨條件勾選）。 */
    val selected: Map<String, AssetDto> = emptyMap(),
    /** 報銷對話框（null 代表沒有開啟）。 */
    val writeOff: WriteOffDraft? = null,
    /** 匯出對話框（null 代表沒有開啟）。 */
    val exportDraft: ExportDraft? = null,
    /** 審核後一次更新／清除已報銷的對話框（null 代表沒有開啟）。 */
    val review: ReviewDraft? = null,
    val exporting: Boolean = false,
    /** 匯出完成、等待使用者選擇存檔位置的檔案。 */
    val pendingExport: AssetRepository.ExportedFile? = null,
    /** 資產已改為「已報銷」，但報銷清單還沒存檔：提醒使用者再存一次。 */
    val unsavedWriteOff: AssetRepository.ExportedFile? = null,
    /** 批次存放辦公室的對話框（null 代表沒有開啟）；放在 ViewModel，前往平面圖選房間再回來時仍保留。 */
    val storeOffice: StoreOfficeDraft? = null,
) {
    val hasMore: Boolean get() = page + 1 < totalPages
    val hasFilters: Boolean get() = keyword.isNotBlank() || location != null || custodian != null ||
        expiry != ExpiryFilter.ALL || agentExtra != null || reviewStatus != null || office != null || noOffice

    fun toFilters() = (agentExtra ?: AssetRepository.Filters()).copy(
        keyword = keyword, locationId = location?.id, managerId = custodian?.id, expiryStatus = expiry.apiValue,
        reviewStatus = reviewStatus,
        officeId = office?.id, noOffice = noOffice && office == null,
    )
}

class AssetListViewModel(private val repo: AssetRepository, val isAdmin: Boolean) : ViewModel() {

    private val _state = MutableStateFlow(AssetListUiState())
    val state: StateFlow<AssetListUiState> = _state.asStateFlow()

    fun onKeywordChange(v: String) = _state.update { it.copy(keyword = v) }

    // 選擇篩選條件後立即重新查詢
    fun setLocation(ref: RefDto?) { _state.update { it.copy(location = ref) }; refresh() }
    fun setCustodian(ref: RefDto?) { _state.update { it.copy(custodian = ref) }; refresh() }
    fun setExpiry(f: ExpiryFilter) { _state.update { it.copy(expiry = f) }; refresh() }

    /** 存放辦公室篩選：office = null 且 noOffice = false 代表全部。 */
    fun setOfficeFilter(office: RefDto?, noOffice: Boolean) {
        _state.update { it.copy(office = office, noOffice = noOffice && office == null) }
        refresh()
    }

    fun setReviewStatus(status: String?) { _state.update { it.copy(reviewStatus = status) }; refresh() }

    private suspend fun loadReviewCounts() {
        when (val r = repo.reviewCounts()) {
            is ApiResult.Success -> _state.update { it.copy(reviewCounts = r.data) }
            is ApiResult.Failure -> Unit   // 筆數載入失敗不影響清單
        }
    }

    // ---------------- 勾選與匯出 ----------------

    fun toggleSelected(asset: AssetDto) = _state.update {
        it.copy(selected = if (asset.id in it.selected) it.selected - asset.id else it.selected + (asset.id to asset))
    }

    /** 勾選目前清單上已載入的全部資產。 */
    fun selectAllLoaded() = _state.update { it.copy(selected = it.selected + it.items.associateBy { a -> a.id }) }

    fun clearSelection() = _state.update { it.copy(selected = emptyMap()) }

    // ---------------- 報銷 ----------------

    /** 開啟報銷對話框；「新增」（請直接刪除）與「已報銷」的資產不能報銷，會列出來並略過。 */
    fun startWriteOff() {
        val (allowed, excluded) = _state.value.selected.values.sortedBy { it.assetCode }
            .partition { it.reviewStatus == ReviewStatus.IN_USE || it.reviewStatus == ReviewStatus.MODIFIED }
        if (allowed.isEmpty() && excluded.isEmpty()) return
        _state.update {
            it.copy(
                writeOff = WriteOffDraft(
                    title = AppPrefs.getString(WriteOffDraft.PREF_TITLE, WriteOffDraft.DEFAULT_TITLE),
                    rows = allowed.map { a -> WriteOffRow(a.id, a.assetCode, a.itemName, a.quantity, a.quantity.toString(), WriteOffDraft.DEFAULT_REASON) },
                    excluded = excluded,
                ),
            )
        }
    }

    private fun updateWriteOff(f: (WriteOffDraft) -> WriteOffDraft) =
        _state.update { s -> s.copy(writeOff = s.writeOff?.let(f)) }

    private fun updateRow(id: String, f: (WriteOffRow) -> WriteOffRow) =
        updateWriteOff { d -> d.copy(rows = d.rows.map { if (it.id == id) f(it) else it }) }

    fun setWriteOffTitle(v: String) = updateWriteOff { it.copy(title = v.take(200)) }
    fun setWriteOffBatchReason(v: String) = updateWriteOff { it.copy(batchReason = v.take(500)) }
    fun setWriteOffReason(id: String, v: String) = updateRow(id) { it.copy(reason = v.take(500)) }
    fun setWriteOffQuantity(id: String, v: String) = updateRow(id) { it.copy(quantity = v.filter { c -> c.isDigit() }.take(9)) }

    /** 將同一個報廢原因套用到全部。 */
    fun applyWriteOffReason() = updateWriteOff { d -> d.copy(rows = d.rows.map { it.copy(reason = d.batchReason.trim()) }) }

    fun cancelWriteOff() = _state.update { it.copy(writeOff = null) }

    /** 將資產改為「已報銷」並取得報銷清單。 */
    fun confirmWriteOff() {
        val d = _state.value.writeOff ?: return
        if (d.working || !d.valid) return
        AppPrefs.putString(WriteOffDraft.PREF_TITLE, d.title.trim())
        updateWriteOff { it.copy(working = true, error = null) }
        viewModelScope.launch {
            val items = d.rows.map { WriteOffItemDto(it.id, it.quantity.toInt(), it.reason.trim()) }
            when (val r = repo.writeOff(d.title, items)) {
                is ApiResult.Success -> {
                    writeOffFile = r.data
                    _state.update {
                        it.copy(
                            writeOff = null, selected = emptyMap(), pendingExport = r.data,
                            message = tr("${items.size} 筆資產已改為「已報銷」，請選擇報銷清單的存檔位置", "${items.size} assets are now written off. Choose where to save the list."),
                        )
                    }
                    refresh()
                }
                is ApiResult.Failure -> updateWriteOff { it.copy(working = false, error = r.error.toUserMessage()) }
            }
        }
    }

    /** 目前待存檔的報銷清單；用來分辨 pendingExport 是一般匯出還是報銷清單。 */
    private var writeOffFile: AssetRepository.ExportedFile? = null

    fun retrySaveWriteOff() = _state.update { it.copy(pendingExport = it.unsavedWriteOff, unsavedWriteOff = null) }

    fun discardWriteOffFile() {
        writeOffFile = null
        _state.update { it.copy(unsavedWriteOff = null) }
    }

    // ---------------- 匯出 ----------------

    fun startExport() = _state.update {
        it.copy(exportDraft = ExportDraft(scope = if (it.selected.isEmpty()) ExportScope.ALL else ExportScope.SELECTED))
    }

    fun setExportScope(scope: ExportScope) = _state.update { it.copy(exportDraft = it.exportDraft?.copy(scope = scope, error = null)) }
    fun setExportFormat(format: ExportFormat) = _state.update { it.copy(exportDraft = it.exportDraft?.copy(format = format, error = null)) }
    fun cancelExport() = _state.update { it.copy(exportDraft = null) }

    fun confirmExport() {
        val s = _state.value
        val d = s.exportDraft ?: return
        if (s.exporting) return
        val body = ExportRequestDto(
            ids = if (d.scope == ExportScope.SELECTED) s.selected.keys.toList() else null,
            reviewStatuses = d.scope.status?.let { listOf(it) },
            format = if (d.format == ExportFormat.CSV) "CSV" else null,
        )
        _state.update { it.copy(exporting = true, exportDraft = d.copy(error = null)) }
        viewModelScope.launch {
            when (val r = if (d.format == ExportFormat.PHOTOS) repo.exportPhotos(body) else repo.export(body)) {
                is ApiResult.Success -> _state.update { it.copy(exporting = false, exportDraft = null, pendingExport = r.data) }
                is ApiResult.Failure -> _state.update {
                    it.copy(exporting = false, exportDraft = it.exportDraft?.copy(error = r.error.toUserMessage()))
                }
            }
        }
    }

    /** 使用者已選擇存檔位置（saved = true）或取消。 */
    fun exportHandled(saved: Boolean, error: String? = null) {
        val file = _state.value.pendingExport
        val isWriteOff = file != null && file === writeOffFile
        if (saved && isWriteOff) writeOffFile = null
        _state.update {
            it.copy(
                pendingExport = null,
                unsavedWriteOff = if (isWriteOff && !saved) file else null,
                message = error ?: if (saved) tr("已儲存「${file?.fileName}」", "Saved \"${file?.fileName}\"") else it.message,
            )
        }
    }

    // ---------------- ICDF 審核後一次更新 ----------------

    /** 列出某個審核狀態的全部資產，讓使用者排除不更新的項目。 */
    fun startReview(status: String) {
        _state.update { it.copy(review = ReviewDraft(status)) }
        viewModelScope.launch {
            when (val r = repo.allWithStatus(status)) {
                is ApiResult.Success -> updateReview { it.copy(loading = false, items = r.data) }
                is ApiResult.Failure -> updateReview { it.copy(loading = false, error = r.error.toUserMessage()) }
            }
        }
    }

    private fun updateReview(f: (ReviewDraft) -> ReviewDraft) = _state.update { s -> s.copy(review = s.review?.let(f)) }

    fun toggleReviewItem(id: String) = updateReview {
        it.copy(excluded = if (id in it.excluded) it.excluded - id else it.excluded + id)
    }

    fun setAllReviewItems(included: Boolean) = updateReview {
        it.copy(excluded = if (included) emptySet() else it.items.map { a -> a.id }.toSet())
    }

    fun askPurge() = updateReview { it.copy(confirmingPurge = true) }
    fun backFromPurge() = updateReview { it.copy(confirmingPurge = false) }
    fun cancelReview() = _state.update { it.copy(review = null) }

    fun confirmReview() {
        val d = _state.value.review ?: return
        val ids = d.includedIds
        if (d.working || ids.isEmpty()) return
        val purge = d.status == ReviewStatus.DISPOSED
        if (purge && !d.confirmingPurge) return
        updateReview { it.copy(working = true, error = null) }
        viewModelScope.launch {
            when (val r = if (purge) repo.purge(ids) else repo.approve(d.status, ids)) {
                is ApiResult.Success -> {
                    val n = r.data.processed
                    val skipped = if (r.data.skipped > 0) tr("，${r.data.skipped} 筆狀態已改變，未處理", "; ${r.data.skipped} changed in the meantime and were skipped") else ""
                    _state.update {
                        it.copy(
                            review = null, selected = it.selected - ids.toSet(),
                            message = (if (purge) tr("已永久刪除 $n 筆資產", "Permanently deleted $n assets") else tr("已將 $n 筆資產更新為「使用中」", "$n assets are now in use")) + skipped,
                        )
                    }
                    refresh()
                }
                is ApiResult.Failure -> updateReview { it.copy(working = false, confirmingPurge = false, error = r.error.toUserMessage()) }
            }
        }
    }

    /** 匯入會覆蓋全部資產，原本的勾選與篩選已不適用。 */
    fun onImported() {
        _state.update { it.copy(selected = emptyMap()) }
        loadOptions()
        clearFilters()
    }

    fun clearFilters() {
        _state.update {
            it.copy(keyword = "", location = null, custodian = null, expiry = ExpiryFilter.ALL,
                office = null, noOffice = false,
                agentExtra = null, agentExtraLabel = null, reviewStatus = null)
        }
        refresh()
    }

    /** 套用 AI 助理解析出的條件，讓主清單顯示同樣的結果。 */
    fun applyAgentFilters(f: AgentFiltersDto) {
        val extra = AssetRepository.Filters(
            itemName = f.itemName, assetCode = f.assetCode, techMission = f.techMission,
            purchasedFrom = f.purchasedFrom, purchasedTo = f.purchasedTo,
            expiresFrom = f.expiresFrom, expiresTo = f.expiresTo, minQuantity = f.minQuantity,
            itemNames = f.itemNames?.takeIf { it.isNotEmpty() },
        )
        val labels = buildList {
            f.itemNames?.takeIf { it.isNotEmpty() }?.let { add(tr("名稱：", "name: ") + it.joinToString("、")) }
            f.itemName?.let { add(tr("名稱含「$it」", "name contains \"$it\"")) }
            f.assetCode?.let { add(tr("編號 $it", "code $it")) }
            f.techMission?.let { add(tr("技術團：$it", "mission: $it")) }
            if (f.purchasedFrom != null || f.purchasedTo != null) add(tr("購置日期 ${range(f.purchasedFrom, f.purchasedTo)}", "purchased ${range(f.purchasedFrom, f.purchasedTo)}"))
            if (f.expiresFrom != null || f.expiresTo != null) add(tr("到期日 ${range(f.expiresFrom, f.expiresTo)}", "expires ${range(f.expiresFrom, f.expiresTo)}"))
            f.minQuantity?.let { add(tr("數量 ≥ $it", "quantity ≥ $it")) }
        }
        _state.update {
            it.copy(
                keyword = f.keyword.orEmpty(),
                location = f.location,
                custodian = f.custodian,
                expiry = ExpiryFilter.entries.firstOrNull { e -> e.apiValue == f.expiryStatus } ?: ExpiryFilter.ALL,
                office = null,
                noOffice = false,
                reviewStatus = f.reviewStatus,
                agentExtra = if (labels.isEmpty()) null else extra,
                agentExtraLabel = labels.takeIf { l -> l.isNotEmpty() }?.joinToString("、"),
                mode = PickMode.VIEW,
            )
        }
        refresh()
    }

    private fun range(from: String?, to: String?) =
        "${from.orEmpty()}～${to.orEmpty()}"

    /** 載入「放置地點」「保管人」選項（篩選用）。 */
    fun loadOptions() = viewModelScope.launch {
        val locs = when (val r = repo.locations()) {
            is ApiResult.Success -> r.data.map { RefDto(it.id, it.name) }
            is ApiResult.Failure -> null
        }
        val mgrs = if (!isAdmin) null else when (val r = repo.managers()) {
            is ApiResult.Success -> r.data.map { RefDto(it.id, it.displayName) }
            is ApiResult.Failure -> null
        }
        val offices = when (val r = repo.listOffices()) {
            is ApiResult.Success -> r.data
            is ApiResult.Failure -> null
        }
        _state.update {
            it.copy(
                locationOptions = locs ?: it.locationOptions,
                custodianOptions = mgrs ?: it.custodianOptions,
                officeOptions = offices ?: it.officeOptions,
            )
        }
    }

    // ---------------- 批次存放辦公室 ----------------

    fun startStoreOffice() {
        if (_state.value.selected.isEmpty()) return
        _state.update { it.copy(storeOffice = StoreOfficeDraft()) }
    }

    private fun updateStoreOffice(f: (StoreOfficeDraft) -> StoreOfficeDraft) =
        _state.update { s -> s.copy(storeOffice = s.storeOffice?.let(f)) }

    /** 只有有平面圖的地點可選；換地點時清除已選的辦公室。 */
    fun setStoreSite(site: NavLocation) {
        if (!site.hasFloorPlan) return
        updateStoreOffice { if (it.site == site) it else it.copy(site = site, office = null) }
    }

    /** 從平面圖選房間回來。 */
    fun setStoreOfficePick(pick: OfficePick) = updateStoreOffice {
        it.copy(site = NavLocation.fromId(pick.siteId) ?: it.site, office = pick, clear = false)
    }

    fun setStoreClear(clear: Boolean) = updateStoreOffice { it.copy(clear = clear) }

    fun cancelStoreOffice() = _state.update { it.copy(storeOffice = null) }

    /** 從移動確認頁返回對話框。 */
    fun backFromStoreConfirm() = updateStoreOffice { it.copy(moves = null) }

    /**
     * 按下確定：若有資產目前在「其他」辦公室（清除時：已有辦公室），先列出讓使用者確認；否則直接存放。
     */
    fun submitStoreOffice() {
        val s = _state.value
        val d = s.storeOffice ?: return
        if (d.saving || (!d.clear && d.office == null)) return
        val target = if (d.clear) null else d.office
        val toLabel = target?.label() ?: tr("（無）", "(none)")
        val moves = s.selected.values
            .filter { a ->
                val o = a.office ?: return@filter false
                target == null || o.siteCode != target.siteId || o.floor != target.floor || o.roomCode != target.roomCode
            }
            .sortedBy { it.assetCode }
            .map { OfficeMove(it.assetCode, it.itemName, it.office!!.label(), toLabel) }
        if (moves.isNotEmpty()) updateStoreOffice { it.copy(moves = moves) } else assignOffice()
    }

    /** 確認頁按下「確認」後才真正寫入。 */
    fun confirmStoreOffice() = assignOffice()

    private fun assignOffice() {
        val s = _state.value
        val d = s.storeOffice ?: return
        if (d.saving) return
        val target = if (d.clear) null else d.office ?: return
        updateStoreOffice { it.copy(saving = true) }
        viewModelScope.launch {
            val body = target?.let { OfficeTargetDto(it.siteId, it.floor, it.roomCode, it.roomName.ifBlank { null }) }
            when (val r = repo.assignOffice(s.selected.keys.toList(), body)) {
                is ApiResult.Success -> {
                    val n = r.data.updated + r.data.unchanged
                    val k = r.data.moved
                    val skipped = r.data.skipped.size
                    val msg = buildString {
                        if (target == null) {
                            append(tr("已清除 $n 筆資產的存放辦公室", "Cleared the office of $n assets"))
                        } else {
                            val label = target.label()
                            append(tr("已將 $n 筆資產存放到 $label", "Stored $n assets in $label"))
                            if (k > 0) append(tr("（其中 $k 筆從其他辦公室移入）", " ($k moved from another office)"))
                        }
                        if (skipped > 0) append(tr("；$skipped 筆已不存在，未處理", "; $skipped no longer exist and were skipped"))
                    }
                    _state.update { it.copy(storeOffice = null, selected = emptyMap(), message = msg) }
                    refresh()
                    loadOptions()
                }
                is ApiResult.Failure -> {
                    updateStoreOffice { it.copy(saving = false) }
                    _state.update { it.copy(message = r.error.toUserMessage()) }
                }
            }
        }
    }

    /** 重新載入第一頁（進入畫面、搜尋、新增／修改／刪除後）。 */
    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch { loadReviewCounts() }
        viewModelScope.launch {
            when (val r = repo.search(_state.value.toFilters(), page = 0)) {
                is ApiResult.Success -> _state.update {
                    it.copy(loading = false, items = r.data.items, page = 0,
                        totalPages = r.data.totalPages, totalItems = r.data.totalItems)
                }
                // 失敗時保留畫面上原有的清單，只顯示錯誤
                is ApiResult.Failure -> _state.update { it.copy(loading = false, error = r.error.toUserMessage()) }
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (!s.hasMore || s.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val r = repo.search(s.toFilters(), page = s.page + 1)) {
                is ApiResult.Success -> _state.update {
                    it.copy(loadingMore = false, items = it.items + r.data.items, page = r.data.page,
                        totalPages = r.data.totalPages, totalItems = r.data.totalItems)
                }
                is ApiResult.Failure -> _state.update { it.copy(loadingMore = false, message = r.error.toUserMessage()) }
            }
        }
    }

    fun setMode(mode: PickMode) = _state.update { it.copy(mode = mode) }

    /** 只有「新增」的資產能直接刪除，其他一律走報銷（後端也會擋下）。 */
    fun requestDelete(asset: AssetDto) = _state.update {
        if (asset.reviewStatus == ReviewStatus.NEW) {
            it.copy(pendingDelete = asset, mode = PickMode.VIEW)
        } else {
            it.copy(message = tr("只有「新增」的資產可以直接刪除；其他資產請勾選後按「報銷」。", "Only new assets can be deleted. Select other assets and tap Write off."))
        }
    }

    /** 已報銷的資產要先撤回才能修改。 */
    fun canEdit(asset: AssetDto): Boolean {
        val ok = asset.reviewStatus != ReviewStatus.DISPOSED
        if (!ok) _state.update { it.copy(message = tr("已報銷的資產不能修改，請先到詳情頁撤回報銷。", "Written-off assets cannot be edited. Withdraw the write-off first.")) }
        return ok
    }

    fun dismissDelete() = _state.update { it.copy(pendingDelete = null) }

    fun confirmDelete() {
        val target = _state.value.pendingDelete ?: return
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            when (val r = repo.delete(target.id)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(deleting = false, pendingDelete = null, selected = it.selected - target.id, message = tr("已刪除「${target.itemName}」", "Deleted \"${target.itemName}\"")) }
                    refresh()
                }
                is ApiResult.Failure -> _state.update {
                    it.copy(deleting = false, pendingDelete = null, message = r.error.toUserMessage())
                }
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}

/** 報銷的一列；quantity 為要報銷的數量，小於 available 時會拆成兩筆。 */
data class WriteOffRow(
    val id: String,
    val assetCode: String,
    val itemName: String,
    val available: Int,
    val quantity: String,
    val reason: String,
) {
    val quantityValid: Boolean get() = (quantity.toIntOrNull() ?: 0) in 1..available
}

data class WriteOffDraft(
    /** 清單標題，會記住上次輸入的內容。 */
    val title: String,
    val rows: List<WriteOffRow>,
    /** 已勾選但不能報銷的資產。 */
    val excluded: List<AssetDto> = emptyList(),
    val batchReason: String = DEFAULT_REASON,
    val working: Boolean = false,
    val error: String? = null,
) {
    val valid: Boolean get() = title.isNotBlank() && rows.isNotEmpty() && rows.all { it.quantityValid && it.reason.isNotBlank() }

    companion object {
        const val PREF_TITLE = "writeOffListTitle"
        const val DEFAULT_TITLE = "索馬利蘭政府資料中心與資訊安全能提升計畫 報銷清單"
        const val DEFAULT_REASON = "超過使用年限且損壞"
    }
}

enum class ExportScope(val status: String? = null) {
    SELECTED, ALL, NEW(ReviewStatus.NEW), MODIFIED(ReviewStatus.MODIFIED), DISPOSED(ReviewStatus.DISPOSED)
}

/** PHOTOS：同一份 Excel 加上照片的 ZIP。 */
enum class ExportFormat { XLSX, CSV, PHOTOS }

data class ExportDraft(val scope: ExportScope, val format: ExportFormat = ExportFormat.XLSX, val error: String? = null)

/** status 為 NEW／MODIFIED 時更新為「使用中」；DISPOSED 時永久刪除。 */
data class ReviewDraft(
    val status: String,
    val loading: Boolean = true,
    val items: List<AssetDto> = emptyList(),
    val excluded: Set<String> = emptySet(),
    val confirmingPurge: Boolean = false,
    val working: Boolean = false,
    val error: String? = null,
) {
    val includedIds: List<String> get() = items.map { it.id }.filterNot { it in excluded }
}

/** 在平面圖上選到的房間；siteId 為 NavLocation.id。 */
data class OfficePick(val siteId: String, val floor: String, val roomCode: String, val roomName: String) {
    fun label(): String = officeLabel(siteId, floor, roomCode, roomName)

    /** 經由 SavedStateHandle 傳回（Bundle 支援 ArrayList<String>）。 */
    fun toList(): ArrayList<String> = arrayListOf(siteId, floor, roomCode, roomName)

    companion object {
        const val RESULT_KEY = "officePick"

        fun fromList(list: List<String>?): OfficePick? =
            list?.takeIf { it.size == 4 }?.let { OfficePick(it[0], it[1], it[2], it[3]) }
    }
}

/** 確認頁的一列：資產目前在 from，將移到 to。 */
data class OfficeMove(val assetCode: String, val itemName: String, val from: String, val to: String)

data class StoreOfficeDraft(
    val site: NavLocation = NavLocation.DATA_CENTER,
    val office: OfficePick? = null,
    /** true：清除所選資產的存放辦公室。 */
    val clear: Boolean = false,
    /** 非 null 時顯示移動確認頁（列出目前在其他辦公室的資產）。 */
    val moves: List<OfficeMove>? = null,
    val saving: Boolean = false,
)
