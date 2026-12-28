package icdf.sndc.ims.ui.assets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.AppError
import icdf.sndc.ims.data.remote.AssetRequestDto
import icdf.sndc.ims.data.remote.RefDto
import icdf.sndc.ims.ui.common.toUserMessage
import icdf.sndc.ims.ui.common.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/** 新增資產時選好、等建立後才上傳的照片。 */
class PendingPhoto(val item: PhotoItem, val jpeg: ByteArray)

data class AssetFormUiState(
    val isEdit: Boolean = false,
    /** 欄位 key → 輸入內容（放置地點與保管人除外）。 */
    val values: Map<String, String> = emptyMap(),
    val location: RefDto? = null,
    val custodian: RefDto? = null,
    /** 必填欄位；修改時只包含原本就有值的欄位（匯入的資料可能缺少部分內容）。 */
    val required: Set<String> = emptySet(),
    val photos: List<PendingPhoto> = emptyList(),
    val locations: List<RefDto> = emptyList(),
    val custodians: List<RefDto> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val loadError: String? = null,
    val message: String? = null,
    val saved: Boolean = false,
    /** 非 null 時顯示提醒視窗：尚未填寫的必填欄位名稱。 */
    val missingFields: List<String>? = null,
    /** 非 null 時顯示提醒視窗：已填寫但格式不正確的欄位名稱。 */
    val invalidFields: List<String>? = null,
) {
    fun value(key: String): String = when (key) {
        Field.LOCATION -> location?.name.orEmpty()
        Field.CUSTODIAN -> custodian?.name.orEmpty()
        else -> values[key].orEmpty()
    }
}

class AssetFormViewModel(private val repo: AssetRepository, private val assetId: String?) : ViewModel() {

    private val _state = MutableStateFlow(
        AssetFormUiState(
            isEdit = assetId != null,
            values = if (assetId == null) Field.ALL.filter { it.default.isNotEmpty() }.associate { it.key to it.default } else emptyMap(),
            required = Field.ALL.filter { it.required }.map { it.key }.toSet(),
        ),
    )
    val state: StateFlow<AssetFormUiState> = _state.asStateFlow()

    /** 資產已建立但照片還沒全部上傳時的 ID；再按一次儲存時不會重複建立。 */
    private var createdId: String? = null

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, loadError = null) }
        viewModelScope.launch {
            val locs = when (val r = repo.locations()) {
                is ApiResult.Success -> r.data.map { RefDto(it.id, it.name) }
                is ApiResult.Failure -> return@launch loadFailed(r.error)
            }
            val custodians = when (val r = repo.managers()) {
                is ApiResult.Success -> r.data.map { RefDto(it.id, it.displayName) }
                is ApiResult.Failure -> return@launch loadFailed(r.error)
            }
            val asset = if (assetId == null) null else when (val r = repo.get(assetId)) {
                is ApiResult.Success -> r.data
                is ApiResult.Failure -> return@launch loadFailed(r.error)
            }
            _state.update { s ->
                val base = s.copy(loading = false, locations = locs, custodians = custodians)
                if (asset == null) base else base.copy(
                    values = Field.ALL.associate { it.key to Field.valueOf(asset, it.key) },
                    location = asset.location,
                    custodian = asset.manager,
                    required = Field.ALL.filter { it.required && Field.valueOf(asset, it.key).isNotBlank() }.map { it.key }.toSet(),
                )
            }
        }
    }

    private fun loadFailed(error: AppError) {
        _state.update { it.copy(loading = false, loadError = error.toUserMessage()) }
    }

    fun update(key: String, value: String) = _state.update {
        val v = if (key == Field.QUANTITY) value.filter { c -> c.isDigit() } else value
        it.copy(values = it.values + (key to v), errors = it.errors - key, message = null)
    }

    fun dismissValidationDialog() = _state.update { it.copy(missingFields = null, invalidFields = null) }

    fun selectLocation(ref: RefDto) = _state.update { it.copy(location = ref, errors = it.errors - Field.LOCATION) }
    fun selectCustodian(ref: RefDto) = _state.update { it.copy(custodian = ref, errors = it.errors - Field.CUSTODIAN) }

    /** 在選單中新增放置地點；成功後自動選取。 */
    fun addLocation(name: String) = viewModelScope.launch {
        when (val r = repo.createLocation(name)) {
            is ApiResult.Success -> {
                val ref = RefDto(r.data.id, r.data.name)
                _state.update { it.copy(locations = (it.locations + ref).sortedBy { l -> l.name }) }
                selectLocation(ref)
            }
            is ApiResult.Failure -> _state.update { it.copy(message = locationError(r.error)) }
        }
    }

    /** 在選單中新增保管人；成功後自動選取。 */
    fun addCustodian(name: String) = viewModelScope.launch {
        when (val r = repo.createManager(name)) {
            is ApiResult.Success -> {
                val ref = RefDto(r.data.id, r.data.displayName)
                _state.update { it.copy(custodians = (it.custodians + ref).sortedBy { c -> c.name }) }
                selectCustodian(ref)
            }
            is ApiResult.Failure -> _state.update { it.copy(message = r.error.toUserMessage()) }
        }
    }

    fun addPhotos(jpegs: List<ByteArray>) = viewModelScope.launch {
        val added = jpegs.map { PendingPhoto(PhotoItem(UUID.randomUUID().toString(), PhotoTools.decode(it)), it) }
        _state.update { it.copy(photos = (it.photos + added).take(MAX_PHOTOS)) }
    }

    fun removePhoto(key: String) = _state.update { it.copy(photos = it.photos.filterNot { p -> p.item.key == key }) }

    fun submit() {
        val s = _state.value
        if (s.saving) return
        val missing = Field.ALL.filter { it.key in s.required && s.value(it.key).isBlank() }
        val invalid = Field.ALL.mapNotNull { spec -> Field.formatError(spec, s.value(spec.key))?.let { spec to it } }
        if (missing.isNotEmpty() || invalid.isNotEmpty()) {
            // 在送出前就擋下：跳出視窗列出未填寫／格式不正確的欄位，欄位下方也會顯示紅字
            _state.update {
                it.copy(
                    errors = missing.associate { f -> f.key to tr("請填寫${f.label}", "${f.label} is required") } +
                        invalid.associate { (f, e) -> f.key to e },
                    message = tr("請修正標示紅色的欄位", "Please fix the fields marked in red"),
                    missingFields = missing.map { f -> f.label },
                    invalidFields = invalid.map { (f, _) -> f.label },
                )
            }
            return
        }
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            val id = assetId ?: createdId
            when (val r = if (id == null) repo.create(s.toRequest()) else repo.update(id, s.toRequest())) {
                is ApiResult.Success -> {
                    if (assetId == null) createdId = r.data.id
                    uploadPhotos(r.data.id)
                }
                // 失敗時保留所有已輸入內容
                is ApiResult.Failure -> _state.update { it.copy(saving = false, errors = serverErrors(r.error), message = formError(r.error)) }
            }
        }
    }

    /** 逐張上傳；已成功的從清單移除，失敗時停在表單讓使用者重試。 */
    private suspend fun uploadPhotos(id: String) {
        for (photo in _state.value.photos) {
            when (val r = repo.uploadImage(id, photo.jpeg)) {
                is ApiResult.Success -> removePhoto(photo.item.key)
                is ApiResult.Failure -> {
                    val left = _state.value.photos.size
                    _state.update {
                        it.copy(saving = false, message = tr("資產已儲存，但還有 $left 張照片沒有上傳成功。請再按一次儲存，或移除照片。", "The asset is saved, but $left photo(s) were not uploaded. Save again, or remove the photos.") +
                            "\n" + r.error.toUserMessage())
                    }
                    return
                }
            }
        }
        _state.update { it.copy(saving = false, saved = true) }
    }

    private fun AssetFormUiState.toRequest(): AssetRequestDto {
        fun text(key: String): String? = value(key).trim().ifEmpty { null }
        fun number(key: String): Double? = text(key)?.let(AssetFormat::parseNumber)
        fun flag(key: String): Boolean? = text(key)?.let { it == Field.YES }
        return AssetRequestDto(
            assetCode = value(Field.CODE).trim(),
            itemName = value(Field.NAME).trim(),
            techMission = text("techMission"),
            acquisitionType = text("acquisitionType"),
            condition = text("condition"),
            category = text("category"),
            projectName = text("projectName"),
            unit = text("unit"),
            fundingSource = text("fundingSource"),
            unitPrice = number(Field.UNIT_PRICE),
            specification = text("specification"),
            currency = text("currency"),
            exchangeRate = number("exchangeRate"),
            purchaseDate = text("purchaseDate"),
            locationId = location?.id,
            managerId = custodian?.id,
            plateNumber = text("plateNumber"),
            usefulLifeYears = number("usefulLifeYears"),
            quantity = value(Field.QUANTITY).trim().toInt(),
            postingDate = text("postingDate"),
            expenseYear = text("expenseYear"),
            procurementNo = text("procurementNo"),
            scrapDate = text("scrapDate"),
            impairmentReason = text("impairmentReason"),
            handoverPlace = text("handoverPlace"),
            disposalMethod = text("disposalMethod"),
            substituteService = flag("substituteService"),
            regionalProject = flag("regionalProject"),
            description = text("description"),
        )
    }

    private fun serverErrors(e: AppError): Map<String, String> = when {
        e is AppError.Validation && e.code == "ASSET_CODE_DUPLICATE" -> mapOf(Field.CODE to tr("此編號已被使用", "This asset code is already in use"))
        e is AppError.Validation -> e.fieldErrors.mapValues { tr("內容不正確，請檢查", "Invalid value, please check") }
        else -> emptyMap()
    }

    private fun formError(e: AppError): String =
        if (e is AppError.Validation && e.code == "ASSET_CODE_DUPLICATE") tr("此編號已被使用，請換一個編號。", "This asset code is already in use. Please use another one.") else e.toUserMessage()

    private fun locationError(e: AppError): String =
        if (e is AppError.Validation && e.code == "LOCATION_NAME_DUPLICATE") tr("此放置地點已存在。", "This location already exists.") else e.toUserMessage()
}
