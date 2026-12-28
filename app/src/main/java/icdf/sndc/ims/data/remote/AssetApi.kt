package icdf.sndc.ims.data.remote

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface AssetApi {
    @GET("assets")
    suspend fun search(
        @Query("keyword") keyword: String?,
        @Query("locationId") locationId: String?,
        @Query("managerId") managerId: String?,
        @Query("expiryStatus") expiryStatus: String?,
        @Query("itemName") itemName: String?,
        @Query("assetCode") assetCode: String?,
        @Query("techMission") techMission: String?,
        @Query("purchasedFrom") purchasedFrom: String?,
        @Query("purchasedTo") purchasedTo: String?,
        @Query("expiresFrom") expiresFrom: String?,
        @Query("expiresTo") expiresTo: String?,
        @Query("minQuantity") minQuantity: Int?,
        @Query("itemNames") itemNames: List<String>?,
        @Query("officeId") officeId: String?,
        @Query("noOffice") noOffice: Boolean?,
        @Query("reviewStatus") reviewStatus: String?,
        @Query("page") page: Int,
        @Query("size") size: Int,
        @Query("sort") sort: String = "itemName,asc",
    ): PageDto<AssetDto>

    @GET("assets/{id}")
    suspend fun get(@Path("id") id: String): AssetDto

    @POST("assets")
    suspend fun create(@Body body: AssetRequestDto): AssetDto

    @PUT("assets/{id}")
    suspend fun update(@Path("id") id: String, @Body body: AssetRequestDto): AssetDto

    @DELETE("assets/{id}")
    suspend fun delete(@Path("id") id: String)

    @Multipart
    @POST("assets/import/preview")
    suspend fun importPreview(@Part file: MultipartBody.Part): ImportPreviewDto

    /** overwritePending：使用者已確認要覆蓋尚未審核的本地變更。 */
    @POST("assets/import/{token}/confirm")
    suspend fun importConfirm(
        @Path("token") token: String,
        @Query("overwritePending") overwritePending: Boolean,
    ): ImportResultDto

    @DELETE("assets/import/{token}")
    suspend fun importDiscard(@Path("token") token: String)

    /** ICDF 格式的 .xlsx 或 .csv；檔名在 Content-Disposition。 */
    @Streaming
    @POST("assets/export")
    suspend fun export(@Body body: ExportRequestDto): Response<ResponseBody>

    /** 同一份 .xlsx 加上照片的 ZIP。 */
    @Streaming
    @POST("assets/export/photos")
    suspend fun exportPhotos(@Body body: ExportRequestDto): Response<ResponseBody>

    /** 報銷：資產改為「已報銷」並回傳報銷清單 .xlsx。 */
    @Streaming
    @POST("assets/export/write-off")
    suspend fun writeOff(@Body body: WriteOffRequestDto): Response<ResponseBody>

    @POST("assets/write-off/withdraw")
    suspend fun withdrawWriteOff(@Body body: IdsRequestDto): ReviewResultDto

    @GET("assets/review/summary")
    suspend fun reviewSummary(): ReviewSummaryDto

    @POST("assets/review/approve")
    suspend fun approve(@Body body: ApproveRequestDto): ReviewResultDto

    @POST("assets/review/purge")
    suspend fun purge(@Body body: IdsRequestDto): ReviewResultDto

    @GET("assets/{id}/images")
    suspend fun images(@Path("id") assetId: String): List<ImageDto>

    @Multipart
    @POST("assets/{id}/images")
    suspend fun uploadImage(@Path("id") assetId: String, @Part file: MultipartBody.Part): ImageDto

    @GET("images/{id}")
    suspend fun imageContent(@Path("id") imageId: String): ResponseBody

    @DELETE("images/{id}")
    suspend fun deleteImage(@Path("id") imageId: String)

    /** 批次設定存放辦公室；office 為 null 代表清除。 */
    @PUT("assets/office")
    suspend fun assignOffice(@Body body: AssignOfficeRequestDto): AssignOfficeResultDto

    @GET("offices")
    suspend fun offices(@Query("siteCode") siteCode: String? = null): List<OfficeDto>

    /** 房間尚未建立辦公室（從未存放過資產）時回傳 404。 */
    @GET("offices/lookup")
    suspend fun lookupOffice(
        @Query("siteCode") siteCode: String,
        @Query("floor") floor: String,
        @Query("roomCode") roomCode: String,
    ): OfficeDto

    @GET("locations")
    suspend fun locations(): List<LocationDto>

    @POST("locations")
    suspend fun createLocation(@Body body: CreateLocationRequest): LocationDto

    @GET("managers")
    suspend fun managers(): List<ManagerDto>

    @POST("managers")
    suspend fun createManager(@Body body: CreateManagerRequest): ManagerDto
}
