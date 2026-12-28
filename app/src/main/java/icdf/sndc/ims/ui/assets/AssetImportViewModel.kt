package icdf.sndc.ims.ui.assets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.ImportPreviewDto
import icdf.sndc.ims.data.remote.ImportResultDto
import icdf.sndc.ims.ui.common.toUserMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import icdf.sndc.ims.ui.common.tr

/**
 * 匯入 ICDF 資產檔（.xlsx／.xls／.csv）：選檔 → 檢查（預覽）→ 確認。檔案包含全部資產，匯入後以檔案內容完全覆蓋。
 * 檢查只讀檔與比對，不會改動資料庫；有任何錯誤就不能確認。
 */
data class AssetImportUiState(
    val fileName: String? = null,
    val bytes: ByteArray? = null,
    val checking: Boolean = false,
    val preview: ImportPreviewDto? = null,
    /** 使用者已確認要覆蓋尚未審核的本地變更。 */
    val overwritePending: Boolean = false,
    val confirming: Boolean = false,
    val result: ImportResultDto? = null,
    val error: String? = null,
) {
    val canConfirm: Boolean get() = preview?.token != null && (preview.pendingCount == 0 || overwritePending)
}

class AssetImportViewModel(private val repo: AssetRepository) : ViewModel() {

    private val _state = MutableStateFlow(AssetImportUiState())
    val state: StateFlow<AssetImportUiState> = _state.asStateFlow()

    fun fileSelected(name: String, bytes: ByteArray) {
        discardPreview()
        _state.value = AssetImportUiState(fileName = name, bytes = bytes)
    }

    fun fileTooLarge() = _state.update { it.copy(error = tr("檔案超過 10 MB，請確認是否選對檔案。", "The file is larger than 10 MB. Please check that it is the right file.")) }

    fun fileUnreadable() = _state.update { it.copy(error = tr("無法讀取這個檔案，請重新選擇。", "Could not read this file. Please choose it again.")) }

    fun setOverwritePending(v: Boolean) = _state.update { it.copy(overwritePending = v) }

    fun check() {
        val s = _state.value
        val bytes = s.bytes ?: return
        _state.update { it.copy(checking = true, error = null, preview = null, overwritePending = false) }
        viewModelScope.launch {
            when (val r = repo.previewImport(s.fileName ?: "import.xlsx", bytes)) {
                is ApiResult.Success -> _state.update { it.copy(checking = false, preview = r.data) }
                is ApiResult.Failure -> _state.update { it.copy(checking = false, error = r.error.toUserMessage()) }
            }
        }
    }

    fun confirm() {
        val s = _state.value
        val token = s.preview?.token ?: return
        if (s.confirming || !s.canConfirm) return
        _state.update { it.copy(confirming = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.confirmImport(token, s.overwritePending)) {
                is ApiResult.Success -> _state.update { it.copy(confirming = false, result = r.data, preview = null) }
                // 預覽過期（10 分鐘）或其他錯誤：請使用者重新檢查
                is ApiResult.Failure -> _state.update {
                    it.copy(confirming = false, preview = null, error = r.error.toUserMessage() + tr("\n請重新按「檢查檔案」。", "\nPlease tap \"Check file\" again."))
                }
            }
        }
    }

    /** 關閉匯入視窗時呼叫：清掉伺服器上尚未確認的預覽與畫面狀態。 */
    fun reset() {
        discardPreview()
        _state.value = AssetImportUiState()
    }

    private fun discardPreview() {
        val token = _state.value.preview?.token ?: return
        viewModelScope.launch { repo.discardImport(token) }
    }
}
