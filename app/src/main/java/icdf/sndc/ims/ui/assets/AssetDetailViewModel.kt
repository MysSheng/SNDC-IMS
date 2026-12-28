package icdf.sndc.ims.ui.assets

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.ui.common.toUserMessage
import icdf.sndc.ims.ui.common.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AssetDetailUiState(
    val asset: AssetDto? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val photos: List<PhotoItem> = emptyList(),
    val photoBusy: Boolean = false,
    val confirmDelete: Boolean = false,
    val deleting: Boolean = false,
    /** 顯示「撤回報銷」確認。 */
    val confirmWithdraw: Boolean = false,
    val withdrawing: Boolean = false,
    /** 資產已刪除，或撤回報銷後可能已併回原資產：返回清單。 */
    val closed: Boolean = false,
)

class AssetDetailViewModel(private val repo: AssetRepository, private val id: String, val isAdmin: Boolean) : ViewModel() {

    private val _state = MutableStateFlow(AssetDetailUiState())
    val state: StateFlow<AssetDetailUiState> = _state.asStateFlow()

    /** 已下載的照片，重新讀取時不必再下載一次。 */
    private val photoCache = mutableMapOf<String, ImageBitmap>()

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            when (val r = repo.get(id)) {
                is ApiResult.Success -> {
                    _state.update { it.copy(loading = false, asset = r.data) }
                    loadPhotos()
                }
                is ApiResult.Failure -> _state.update { it.copy(loading = false, error = r.error.toUserMessage()) }
            }
        }
    }

    fun askDelete() = _state.update { it.copy(confirmDelete = true) }
    fun dismissDelete() = _state.update { it.copy(confirmDelete = false) }

    fun delete() {
        _state.update { it.copy(deleting = true) }
        viewModelScope.launch {
            when (val r = repo.delete(id)) {
                is ApiResult.Success -> _state.update { it.copy(deleting = false, confirmDelete = false, closed = true) }
                is ApiResult.Failure -> _state.update {
                    it.copy(deleting = false, confirmDelete = false, error = r.error.toUserMessage())
                }
            }
        }
    }

    private suspend fun loadPhotos() {
        val list = when (val r = repo.images(id)) {
            is ApiResult.Success -> r.data
            is ApiResult.Failure -> return _state.update { it.copy(error = r.error.toUserMessage()) }
        }
        _state.update { it.copy(photos = list.map { p -> PhotoItem(p.id, photoCache[p.id]) }) }
        for (p in list) {
            if (p.id in photoCache) continue
            val content = repo.imageContent(p.id)
            if (content is ApiResult.Failure) {
                _state.update { it.copy(error = tr("有照片無法載入：", "A photo could not be loaded: ") + content.error.toUserMessage()) }
                continue
            }
            val image = PhotoTools.decode((content as ApiResult.Success).data) ?: continue
            photoCache[p.id] = image
            _state.update { s -> s.copy(photos = s.photos.map { if (it.key == p.id) it.copy(image = image) else it }) }
        }
    }

    fun addPhotos(jpegs: List<ByteArray>) = photoAction {
        jpegs.firstNotNullOfOrNull { repo.uploadImage(id, it) as? ApiResult.Failure }
    }

    fun removePhoto(key: String) = photoAction { repo.deleteImage(key) as? ApiResult.Failure }

    private fun photoAction(action: suspend () -> ApiResult.Failure?) {
        _state.update { it.copy(photoBusy = true, error = null) }
        viewModelScope.launch {
            val failure = action()
            loadPhotos()
            _state.update { it.copy(photoBusy = false, error = failure?.error?.toUserMessage() ?: it.error) }
        }
    }

    fun askWithdraw() = _state.update { it.copy(confirmWithdraw = true) }
    fun dismissWithdraw() = _state.update { it.copy(confirmWithdraw = false) }

    fun withdraw() {
        _state.update { it.copy(withdrawing = true) }
        viewModelScope.launch {
            when (val r = repo.withdrawWriteOff(id)) {
                is ApiResult.Success -> _state.update { it.copy(withdrawing = false, confirmWithdraw = false, closed = true) }
                is ApiResult.Failure -> _state.update { it.copy(withdrawing = false, confirmWithdraw = false, error = r.error.toUserMessage()) }
            }
        }
    }
}
