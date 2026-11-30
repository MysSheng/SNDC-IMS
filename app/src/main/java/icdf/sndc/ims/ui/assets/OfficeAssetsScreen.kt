package icdf.sndc.ims.ui.assets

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import icdf.sndc.ims.data.AssetRepository
import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.AppError
import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.data.remote.OfficeDto
import icdf.sndc.ims.ui.common.LanguageToggle
import icdf.sndc.ims.ui.common.toUserMessage
import icdf.sndc.ims.ui.common.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OfficeAssetsUiState(
    val office: OfficeDto? = null,
    /** 這間辦公室還沒有資料列（從未存放過資產）。 */
    val notFound: Boolean = false,
    val items: List<AssetDto> = emptyList(),
    val totalItems: Long = 0,
    val page: Int = 0,
    val totalPages: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
) {
    val hasMore: Boolean get() = page + 1 < totalPages
}

/** 智慧導航「查看資產」：列出某間辦公室目前存放的資產。 */
class OfficeAssetsViewModel(
    private val repo: AssetRepository,
    private val siteId: String,
    private val floor: String,
    private val roomCode: String,
) : ViewModel() {

    private val _state = MutableStateFlow(OfficeAssetsUiState())
    val state: StateFlow<OfficeAssetsUiState> = _state.asStateFlow()

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val office = when (val r = repo.lookupOffice(siteId, floor, roomCode)) {
                is ApiResult.Success -> r.data
                is ApiResult.Failure -> {
                    val err = r.error
                    if (err is AppError.Validation && err.code == "NOT_FOUND") {
                        _state.update { it.copy(loading = false, notFound = true, office = null, items = emptyList(), totalItems = 0) }
                    } else {
                        _state.update { it.copy(loading = false, error = err.toUserMessage()) }
                    }
                    return@launch
                }
            }
            when (val r = repo.search(AssetRepository.Filters(officeId = office.id), page = 0)) {
                is ApiResult.Success -> _state.update {
                    it.copy(loading = false, notFound = false, office = office, items = r.data.items, page = 0,
                        totalPages = r.data.totalPages, totalItems = r.data.totalItems)
                }
                is ApiResult.Failure -> _state.update { it.copy(loading = false, office = office, error = r.error.toUserMessage()) }
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        val office = s.office ?: return
        if (!s.hasMore || s.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        viewModelScope.launch {
            when (val r = repo.search(AssetRepository.Filters(officeId = office.id), page = s.page + 1)) {
                is ApiResult.Success -> _state.update {
                    it.copy(loadingMore = false, items = it.items + r.data.items, page = r.data.page,
                        totalPages = r.data.totalPages, totalItems = r.data.totalItems)
                }
                is ApiResult.Failure -> _state.update { it.copy(loadingMore = false, error = r.error.toUserMessage()) }
            }
        }
    }
}

/**
 * 辦公室資產清單。標題為房間名稱＋樓層；點選資產開啟資產詳情。
 */
@Composable
fun OfficeAssetsScreen(
    viewModel: OfficeAssetsViewModel,
    floor: String,
    roomName: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // 每次回到此畫面（例如從資產詳情返回）都重新讀取
    LaunchedEffect(Unit) { viewModel.load() }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(tr("← 平面圖", "← Floor plan")) }
            Text(
                "$roomName（$floor）",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            LanguageToggle()
        }
        if (!state.notFound && state.office != null) {
            Text(tr("共 ${state.totalItems} 筆資產", "${state.totalItems} assets"), style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.items.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.error != null && state.items.isEmpty() ->
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.error!!, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = viewModel::load) { Text(tr("重試", "Retry")) }
                    }
                state.notFound || state.items.isEmpty() ->
                    Text(
                        tr("這間辦公室還沒有存放資產", "No assets stored in this office yet"),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.align(Alignment.Center),
                    )
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    if (state.error != null) item { Text(state.error!!, color = MaterialTheme.colorScheme.error) }
                    items(state.items, key = { it.id }) { asset ->
                        AssetCard(asset = asset, checked = null, onCheckedChange = {}) { onOpen(asset.id) }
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
}
