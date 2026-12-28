package icdf.sndc.ims.data.remote

import kotlinx.serialization.Serializable

/** 資產相關 DTO，對應 docs/API.md。日期在 API 中為 ISO 格式 YYYY-MM-DD。 */

@Serializable
data class RefDto(val id: String, val name: String)

/** 審核狀態（軟體自用，不會匯出）。 */
object ReviewStatus {
    const val NEW = "NEW"
    const val IN_USE = "IN_USE"
    const val MODIFIED = "MODIFIED"
    const val DISPOSED = "DISPOSED"
}

/** 欄位對應 ICDF 資產檔的 29 欄，另加上審核狀態與存放位置（office）。 */
@Serializable
data class AssetDto(
    val id: String,
    val assetCode: String,
    val itemName: String,
    val techMission: String? = null,
    val acquisitionType: String? = null,
    /** 檔案中的「狀態」欄（例如正常），不是審核狀態。 */
    val condition: String? = null,
    val category: String? = null,
    val projectName: String? = null,
    val unit: String? = null,
    val fundingSource: String? = null,
    /** 只有 ADMIN 收得到。 */
    val unitPrice: Double? = null,
    val specification: String? = null,
    val currency: String? = null,
    val exchangeRate: Double? = null,
    val purchaseDate: String? = null,
    /** 放置地點。 */
    val location: RefDto? = null,
    /** 保管人；只有 ADMIN 收得到。 */
    val manager: RefDto? = null,
    val plateNumber: String? = null,
    val usefulLifeYears: Double? = null,
    val expectedExpiryDate: String? = null,
    /** EXPIRED／EXPIRING_SOON／VALID；缺少購買日期或年限時為 null。 */
    val expiryStatus: String? = null,
    val quantity: Int = 1,
    val postingDate: String? = null,
    val expenseYear: String? = null,
    val procurementNo: String? = null,
    val scrapDate: String? = null,
    val impairmentReason: String? = null,
    val handoverPlace: String? = null,
    val disposalMethod: String? = null,
    val substituteService: Boolean? = null,
    val regionalProject: Boolean? = null,
    val description: String? = null,
    val reviewStatus: String = ReviewStatus.IN_USE,
    /** 是否為只報銷部分數量時拆出來的紀錄。 */
    val split: Boolean = false,
    /** 存放位置（智慧導航平面圖上的房間）；尚未存放時為 null。 */
    val office: OfficeRefDto? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

/** 為 null 的欄位不會送出（Json explicitNulls = false），後端視為空白。 */
@Serializable
data class AssetRequestDto(
    val assetCode: String,
    val itemName: String,
    val techMission: String?,
    val acquisitionType: String?,
    val condition: String?,
    val category: String?,
    val projectName: String?,
    val unit: String?,
    val fundingSource: String?,
    val unitPrice: Double?,
    val specification: String?,
    val currency: String?,
    val exchangeRate: Double?,
    val purchaseDate: String?,
    val locationId: String?,
    val managerId: String?,
    val plateNumber: String?,
    val usefulLifeYears: Double?,
    val quantity: Int,
    val postingDate: String?,
    val expenseYear: String?,
    val procurementNo: String?,
    val scrapDate: String?,
    val impairmentReason: String?,
    val handoverPlace: String?,
    val disposalMethod: String?,
    val substituteService: Boolean?,
    val regionalProject: Boolean?,
    val description: String?,
)

@Serializable
data class ImageDto(val id: String, val contentType: String? = null, val fileSize: Long = 0)

@Serializable
data class IdsRequestDto(val ids: List<String>)

@Serializable
data class ApproveRequestDto(val status: String, val ids: List<String>)

@Serializable
data class ReviewResultDto(val processed: Int = 0, val skipped: Int = 0)

@Serializable
data class ReviewSummaryDto(val counts: Map<String, Long> = emptyMap())

@Serializable
data class ImportErrorDto(val sheet: String? = null, val row: Int? = null, val assetCode: String? = null, val message: String)

@Serializable
data class PendingChangeDto(val assetCode: String, val itemName: String, val reviewStatus: String)

/** 匯入預覽：token 為 null 代表有錯誤，不能確認。 */
@Serializable
data class ImportPreviewDto(
    val token: String? = null,
    val fileName: String? = null,
    val totalRows: Int = 0,
    val createCount: Int = 0,
    val updateCount: Int = 0,
    /** 檔案中沒有、匯入後會從清單移除的筆數。 */
    val removeCount: Int = 0,
    val removeWithPhotos: Int = 0,
    /** 會被覆蓋的本地變更（尚未審核）。 */
    val pendingCount: Int = 0,
    val pendingChanges: List<PendingChangeDto> = emptyList(),
    val newLocations: List<String> = emptyList(),
    val newCustodians: List<String> = emptyList(),
    val errorCount: Int = 0,
    val errors: List<ImportErrorDto> = emptyList(),
)

@Serializable
data class ImportResultDto(val created: Int, val updated: Int, val removed: Int)

/** ids 與 reviewStatuses 皆為 null 代表全部。 */
@Serializable
data class ExportRequestDto(
    val ids: List<String>? = null,
    val reviewStatuses: List<String>? = null,
    /** XLSX 或 CSV；null 為 XLSX。 */
    val format: String? = null,
)

@Serializable
data class PageDto<T>(
    val items: List<T>,
    val page: Int,
    val size: Int,
    val totalItems: Long,
    val totalPages: Int,
)

@Serializable
data class LocationDto(val id: String, val name: String, val description: String? = null)

@Serializable
data class CreateLocationRequest(val name: String)

@Serializable
data class ManagerDto(val id: String, val displayName: String, val userId: String? = null)

@Serializable
data class CreateManagerRequest(val displayName: String)

/** quantity 小於資產數量時，後端會拆成兩筆。 */
@Serializable
data class WriteOffItemDto(val id: String, val quantity: Int, val reason: String)

@Serializable
data class WriteOffRequestDto(val items: List<WriteOffItemDto>, val title: String)

/** 資產上的存放辦公室；siteCode 對應 NavLocation.id，floor 為「1F」，roomCode 為平面圖的房間 id。 */
@Serializable
data class OfficeRefDto(
    val id: String,
    val siteCode: String,
    val floor: String,
    val roomCode: String,
    /** 房間名稱（例如「辦公室 R03」）；可能為 null。 */
    val name: String? = null,
)

/** GET /offices 與 /offices/lookup；assetCount 為目前存放的資產筆數。 */
@Serializable
data class OfficeDto(
    val id: String,
    val siteCode: String,
    val floor: String,
    val roomCode: String,
    val name: String? = null,
    val assetCount: Long = 0,
)

@Serializable
data class OfficeTargetDto(val siteCode: String, val floor: String, val roomCode: String, val roomName: String? = null)

/** office 為 null 代表清除（null 不會送出，後端視為未提供＝清除）。 */
@Serializable
data class AssignOfficeRequestDto(val assetIds: List<String>, val office: OfficeTargetDto?)

/** updated：實際變更筆數；moved：其中從其他辦公室移入的筆數；unchanged：原本就在該辦公室；skipped：找不到或已刪除。 */
@Serializable
data class AssignOfficeResultDto(
    val updated: Int = 0,
    val moved: Int = 0,
    val unchanged: Int = 0,
    val skipped: List<String> = emptyList(),
)
