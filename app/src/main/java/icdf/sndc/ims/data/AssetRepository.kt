package icdf.sndc.ims.data

import icdf.sndc.ims.data.remote.ApiResult
import icdf.sndc.ims.data.remote.AssetApi
import icdf.sndc.ims.data.remote.AssetDto
import icdf.sndc.ims.data.remote.AssetRequestDto
import icdf.sndc.ims.data.remote.AssignOfficeRequestDto
import icdf.sndc.ims.data.remote.AssignOfficeResultDto
import icdf.sndc.ims.data.remote.OfficeDto
import icdf.sndc.ims.data.remote.OfficeTargetDto
import icdf.sndc.ims.data.remote.CreateLocationRequest
import icdf.sndc.ims.data.remote.CreateManagerRequest
import icdf.sndc.ims.data.remote.ExportRequestDto
import icdf.sndc.ims.data.remote.ImportPreviewDto
import icdf.sndc.ims.data.remote.ImportResultDto
import icdf.sndc.ims.data.remote.ApproveRequestDto
import icdf.sndc.ims.data.remote.IdsRequestDto
import icdf.sndc.ims.data.remote.ImageDto
import icdf.sndc.ims.data.remote.ReviewResultDto
import icdf.sndc.ims.data.remote.WriteOffItemDto
import icdf.sndc.ims.data.remote.WriteOffRequestDto
import okhttp3.ResponseBody
import retrofit2.Response
import icdf.sndc.ims.data.remote.toAppError
import icdf.sndc.ims.data.remote.LocationDto
import icdf.sndc.ims.data.remote.ManagerDto
import icdf.sndc.ims.data.remote.PageDto
import icdf.sndc.ims.data.remote.safeApiCall
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 所有資產資料都經由後端 API 存取，App 本身不保存資產資料。 */
class AssetRepository(private val api: AssetApi, private val json: Json, private val exportDir: File) {

    /** 所有條件皆為選填，null 代表不篩選；多個條件會同時套用。 */
    data class Filters(
        val keyword: String? = null,
        val locationId: String? = null,
        val managerId: String? = null,
        val expiryStatus: String? = null,
        // 以下條件目前只由 AI 助理設定
        val itemName: String? = null,
        val assetCode: String? = null,
        val techMission: String? = null,
        val purchasedFrom: String? = null,
        val purchasedTo: String? = null,
        val expiresFrom: String? = null,
        val expiresTo: String? = null,
        val minQuantity: Int? = null,
        /** 名稱完全符合其中任一個（由小管家設定）。 */
        val itemNames: List<String>? = null,
        /** 存放辦公室。 */
        val officeId: String? = null,
        /** true：只列出尚未存放到辦公室的資產（與 officeId 互斥）。 */
        val noOffice: Boolean = false,
        /** 審核狀態：NEW／IN_USE／MODIFIED／DISPOSED。 */
        val reviewStatus: String? = null,
    )

    /** 匯出的檔案：先放在 App 暫存區，等使用者選擇存檔位置。 */
    class ExportedFile(val fileName: String, val file: File) {
        val mimeType: String get() = when (fileName.substringAfterLast('.').lowercase()) {
            "zip" -> "application/zip"
            "csv" -> "text/csv"
            else -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        }
    }

    suspend fun search(filters: Filters, page: Int, size: Int = PAGE_SIZE): ApiResult<PageDto<AssetDto>> =
        safeApiCall(json) {
            api.search(
                keyword = filters.keyword?.trim()?.takeIf { it.isNotEmpty() },
                locationId = filters.locationId,
                managerId = filters.managerId,
                expiryStatus = filters.expiryStatus,
                itemName = filters.itemName,
                assetCode = filters.assetCode,
                techMission = filters.techMission,
                purchasedFrom = filters.purchasedFrom,
                purchasedTo = filters.purchasedTo,
                expiresFrom = filters.expiresFrom,
                expiresTo = filters.expiresTo,
                minQuantity = filters.minQuantity,
                itemNames = filters.itemNames?.takeIf { it.isNotEmpty() },
                officeId = filters.officeId,
                noOffice = if (filters.noOffice && filters.officeId == null) true else null,
                reviewStatus = filters.reviewStatus,
                page = page,
                size = size,
            )
        }

    suspend fun get(id: String): ApiResult<AssetDto> = safeApiCall(json) { api.get(id) }

    suspend fun create(body: AssetRequestDto): ApiResult<AssetDto> = safeApiCall(json) { api.create(body) }

    suspend fun update(id: String, body: AssetRequestDto): ApiResult<AssetDto> =
        safeApiCall(json) { api.update(id, body) }

    suspend fun delete(id: String): ApiResult<Unit> = safeApiCall(json) { api.delete(id) }

    /** 批次存放到辦公室；office 為 null 代表清除存放辦公室。 */
    suspend fun assignOffice(ids: List<String>, office: OfficeTargetDto?): ApiResult<AssignOfficeResultDto> =
        safeApiCall(json) { api.assignOffice(AssignOfficeRequestDto(ids, office)) }

    suspend fun listOffices(siteCode: String? = null): ApiResult<List<OfficeDto>> =
        safeApiCall(json) { api.offices(siteCode) }

    /** 房間沒有辦公室資料時回傳 Failure（AppError.Validation，code = NOT_FOUND）。 */
    suspend fun lookupOffice(siteCode: String, floor: String, roomCode: String): ApiResult<OfficeDto> =
        safeApiCall(json) { api.lookupOffice(siteCode, floor, roomCode) }

    suspend fun locations(): ApiResult<List<LocationDto>> = safeApiCall(json) { api.locations() }

    suspend fun createLocation(name: String): ApiResult<LocationDto> =
        safeApiCall(json) { api.createLocation(CreateLocationRequest(name.trim())) }

    suspend fun managers(): ApiResult<List<ManagerDto>> = safeApiCall(json) { api.managers() }

    suspend fun createManager(name: String): ApiResult<ManagerDto> =
        safeApiCall(json) { api.createManager(CreateManagerRequest(name.trim())) }

    /** 上傳 ICDF 資產檔並檢查（不寫入）。 */
    suspend fun previewImport(fileName: String, bytes: ByteArray): ApiResult<ImportPreviewDto> =
        safeApiCall(json) { api.importPreview(filePart(fileName, bytes, "application/octet-stream")) }

    suspend fun confirmImport(token: String, overwritePending: Boolean): ApiResult<ImportResultDto> =
        safeApiCall(json) { api.importConfirm(token, overwritePending) }

    suspend fun discardImport(token: String): ApiResult<Unit> = safeApiCall(json) { api.importDiscard(token) }

    // ---------------- 審核狀態 ----------------

    /** 每種審核狀態的筆數。 */
    suspend fun reviewCounts(): ApiResult<Map<String, Long>> = safeApiCall(json) { api.reviewSummary().counts }

    /** 讀取某個審核狀態的所有資產（一次更新、清除前讓使用者確認）。 */
    suspend fun allWithStatus(status: String): ApiResult<List<AssetDto>> {
        val all = mutableListOf<AssetDto>()
        var page = 0
        while (true) {
            when (val r = search(Filters(reviewStatus = status), page, MAX_PAGE_SIZE)) {
                is ApiResult.Failure -> return r
                is ApiResult.Success -> {
                    all += r.data.items
                    if (++page >= r.data.totalPages) return ApiResult.Success(all.distinctBy { it.id })
                }
            }
        }
    }

    /** 將「新增」或「已修改」更新為「使用中」。 */
    suspend fun approve(status: String, ids: List<String>): ApiResult<ReviewResultDto> =
        safeApiCall(json) { api.approve(ApproveRequestDto(status, ids)) }

    /** 永久刪除「已報銷」的資產與照片。 */
    suspend fun purge(ids: List<String>): ApiResult<ReviewResultDto> = safeApiCall(json) { api.purge(IdsRequestDto(ids)) }

    suspend fun withdrawWriteOff(id: String): ApiResult<ReviewResultDto> =
        safeApiCall(json) { api.withdrawWriteOff(IdsRequestDto(listOf(id))) }

    // ---------------- 照片 ----------------

    suspend fun images(assetId: String): ApiResult<List<ImageDto>> = safeApiCall(json) { api.images(assetId) }

    suspend fun imageContent(imageId: String): ApiResult<ByteArray> =
        safeApiCall(json) { withContext(Dispatchers.IO) { api.imageContent(imageId).use { it.bytes() } } }

    suspend fun uploadImage(assetId: String, jpeg: ByteArray): ApiResult<ImageDto> =
        safeApiCall(json) { api.uploadImage(assetId, filePart("photo.jpg", jpeg, "image/jpeg")) }

    suspend fun deleteImage(imageId: String): ApiResult<Unit> = safeApiCall(json) { api.deleteImage(imageId) }

    // ---------------- 匯出 ----------------

    /** ICDF 格式的 .xlsx 或 .csv。 */
    suspend fun export(body: ExportRequestDto): ApiResult<ExportedFile> = download { api.export(body) }

    suspend fun exportPhotos(body: ExportRequestDto): ApiResult<ExportedFile> = download { api.exportPhotos(body) }

    /** 報銷並取得報銷清單；成功時資產已改為「已報銷」。 */
    suspend fun writeOff(title: String, items: List<WriteOffItemDto>): ApiResult<ExportedFile> =
        download { api.writeOff(WriteOffRequestDto(items, title.trim())) }

    private fun filePart(fileName: String, bytes: ByteArray, type: String): MultipartBody.Part =
        MultipartBody.Part.createFormData("file", fileName, bytes.toRequestBody(type.toMediaType()))

    /** 邊下載邊寫入暫存檔，照片 ZIP 很大時也不會占用大量記憶體。 */
    private suspend fun download(call: suspend () -> Response<ResponseBody>): ApiResult<ExportedFile> {
        val result = safeApiCall(json) {
            val response = call()
            if (!response.isSuccessful) {
                response to null
            } else {
                withContext(Dispatchers.IO) {
                    exportDir.deleteRecursively()   // 只保留最近一次匯出
                    exportDir.mkdirs()
                    val target = File(exportDir, "export.tmp")
                    response.body()!!.use { body -> target.outputStream().use { body.byteStream().copyTo(it) } }
                    response to ExportedFile(fileName(response.headers()["Content-Disposition"]), target)
                }
            }
        }
        return when (result) {
            is ApiResult.Failure -> result
            is ApiResult.Success -> {
                val (response, file) = result.data
                // 以 Response 接收時 Retrofit 不會丟 HttpException，需自行轉換錯誤
                if (file != null) ApiResult.Success(file)
                else ApiResult.Failure(toAppError(json, response.code(), response.errorBody()?.string()))
            }
        }
    }

    /** 由 Content-Disposition 取得檔名（優先使用 filename*=UTF-8''…）。 */
    private fun fileName(header: String?): String {
        val fallback = "資產清單.xlsx"
        if (header == null) return fallback
        Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(header)?.let {
            return runCatching { URLDecoder.decode(it.groupValues[1], "UTF-8") }.getOrDefault(fallback)
        }
        Regex("filename=\"([^\"]+)\"").find(header)?.let { return it.groupValues[1] }
        return fallback
    }

    companion object {
        const val PAGE_SIZE = 20
        private const val MAX_PAGE_SIZE = 100
    }
}
