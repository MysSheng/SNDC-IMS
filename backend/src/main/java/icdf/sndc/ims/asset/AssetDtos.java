package icdf.sndc.ims.asset;

import icdf.sndc.ims.common.RefDto;
import icdf.sndc.ims.office.OfficeDtos.OfficeRef;
import icdf.sndc.ims.office.OfficeDtos.OfficeTarget;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AssetDtos {

    private AssetDtos() {}

    /**
     * 新增與修改共用（PUT 為整筆取代），欄位對應 ICDF 資產檔的 29 欄。
     * 新增時的必填欄位由 AssetService.requireComplete 檢查；修改時只要求不可把原本有值的必填欄位清空，
     * 因為匯入的資料可能本來就缺少部分欄位。
     */
    public record AssetRequest(
            @NotBlank(message = "Asset code is required")
            @Size(max = 64, message = "Asset code must be at most 64 characters")
            String assetCode,

            @NotBlank(message = "Name is required")
            @Size(max = 200, message = "Name must be at most 200 characters")
            String itemName,

            @Size(max = 100, message = "Technical mission must be at most 100 characters")
            String techMission,

            @Size(max = 100, message = "Acquisition type must be at most 100 characters")
            String acquisitionType,

            @Size(max = 100, message = "Condition must be at most 100 characters")
            String condition,

            @Size(max = 100, message = "Category must be at most 100 characters")
            String category,

            @Size(max = 200, message = "Project must be at most 200 characters")
            String projectName,

            @Size(max = 20, message = "Unit must be at most 20 characters")
            String unit,

            @Size(max = 100, message = "Funding source must be at most 100 characters")
            String fundingSource,

            @DecimalMin(value = "0", message = "Unit price must not be negative")
            @Digits(integer = 14, fraction = 2, message = "Unit price allows at most 14 digits and 2 decimal places")
            BigDecimal unitPrice,

            @Size(max = 2000, message = "Specification must be at most 2000 characters")
            String specification,

            @Size(max = 10, message = "Currency must be at most 10 characters")
            String currency,

            @DecimalMin(value = "0", inclusive = false, message = "Exchange rate must be greater than zero")
            @Digits(integer = 10, fraction = 6, message = "Exchange rate allows at most 6 decimal places")
            BigDecimal exchangeRate,

            /** API 使用 ISO 格式 YYYY-MM-DD。 */
            LocalDate purchaseDate,

            /** 放置地點。 */
            UUID locationId,

            /** 保管人。 */
            UUID managerId,

            @Size(max = 50, message = "Plate number must be at most 50 characters")
            String plateNumber,

            @DecimalMin(value = "0", inclusive = false, message = "Useful life years must be greater than zero")
            @DecimalMax(value = "999.9", message = "Useful life years is too large")
            @Digits(integer = 3, fraction = 1, message = "Useful life years allows at most one decimal place")
            BigDecimal usefulLifeYears,

            /** 未提供時預設為 1。 */
            @Positive(message = "Quantity must be greater than zero")
            Integer quantity,

            LocalDate postingDate,

            @Size(max = 20, message = "Expense year must be at most 20 characters")
            String expenseYear,

            @Size(max = 100, message = "Procurement number must be at most 100 characters")
            String procurementNo,

            LocalDate scrapDate,

            @Size(max = 500, message = "Impairment reason must be at most 500 characters")
            String impairmentReason,

            @Size(max = 200, message = "Handover place must be at most 200 characters")
            String handoverPlace,

            @Size(max = 200, message = "Disposal method must be at most 200 characters")
            String disposalMethod,

            Boolean substituteService,

            Boolean regionalProject,

            @Size(max = 2000, message = "Description must be at most 2000 characters")
            String description
    ) {}

    public record AssetResponse(
            UUID id,
            /** 財產編號；拆分報銷的紀錄為原本的編號。 */
            String assetCode,
            String itemName,
            String techMission,
            String acquisitionType,
            String condition,
            String category,
            String projectName,
            String unit,
            String fundingSource,
            /** 只有 ADMIN 看得到。 */
            BigDecimal unitPrice,
            String specification,
            String currency,
            BigDecimal exchangeRate,
            LocalDate purchaseDate,
            RefDto location,
            /** 保管人；只有 ADMIN 看得到。 */
            RefDto manager,
            String plateNumber,
            BigDecimal usefulLifeYears,
            LocalDate expectedExpiryDate,
            ExpiryStatus expiryStatus,
            int quantity,
            LocalDate postingDate,
            String expenseYear,
            String procurementNo,
            LocalDate scrapDate,
            String impairmentReason,
            String handoverPlace,
            String disposalMethod,
            Boolean substituteService,
            Boolean regionalProject,
            String description,
            /** 審核狀態（軟體自用）。 */
            ReviewStatus reviewStatus,
            /** 是否為拆分報銷產生的紀錄。 */
            boolean split,
            /** 存放辦公室；尚未存放時為 null。 */
            OfficeRef office,
            Instant createdAt,
            Instant updatedAt
    ) {
        static AssetResponse from(Asset a, LocalDate today, int soonDays) {
            LocalDate expiry = ExpiryCalculator.expectedExpiryDate(a.getPurchaseDate(), a.getUsefulLifeYears());
            return new AssetResponse(
                    a.getId(), a.getOfficialCode(), a.getItemName(), a.getTechMission(), a.getAcquisitionType(),
                    a.getCondition(), a.getCategory(), a.getProjectName(), a.getUnit(), a.getFundingSource(),
                    a.getUnitPrice(), a.getSpecification(), a.getCurrency(), a.getExchangeRate(), a.getPurchaseDate(),
                    a.getLocation() == null ? null : new RefDto(a.getLocation().getId(), a.getLocation().getName()),
                    a.getManager() == null ? null : new RefDto(a.getManager().getId(), a.getManager().getDisplayName()),
                    a.getPlateNumber(), a.getUsefulLifeYears(), expiry, ExpiryStatus.of(expiry, today, soonDays),
                    a.getQuantity(), a.getPostingDate(), a.getExpenseYear(), a.getProcurementNo(), a.getScrapDate(),
                    a.getImpairmentReason(), a.getHandoverPlace(), a.getDisposalMethod(), a.getSubstituteService(),
                    a.getRegionalProject(), a.getDescription(), a.getReviewStatus(), a.getSplitFromCode() != null,
                    OfficeRef.of(a.getOffice()), a.getCreatedAt(), a.getUpdatedAt());
        }

        /** 給 USER（免登入檢視）的版本：移除單價與保管人。 */
        public AssetResponse forViewer() {
            return new AssetResponse(id, assetCode, itemName, techMission, acquisitionType, condition, category,
                    projectName, unit, fundingSource, null, specification, currency, exchangeRate, purchaseDate, location,
                    null, plateNumber, usefulLifeYears, expectedExpiryDate, expiryStatus, quantity, postingDate,
                    expenseYear, procurementNo, scrapDate, impairmentReason, handoverPlace, disposalMethod,
                    substituteService, regionalProject, description, reviewStatus, split, office, createdAt, updatedAt);
        }
    }

    /** GET /assets 的查詢條件，全部選填且以 AND 組合。keyword 會同時比對名稱、編號與規格（部分符合）。 */
    public record AssetQuery(
            String keyword,
            String assetCode,
            String itemName,
            String techMission,
            UUID managerId,
            UUID locationId,
            ExpiryStatus expiryStatus,
            LocalDate purchasedFrom,
            LocalDate purchasedTo,
            LocalDate expiresFrom,
            LocalDate expiresTo,
            Integer minQuantity,
            /** 名稱完全符合其中任一個（AI 助理把「椅子／chair」對應到實際名稱，例如辦公椅、電腦椅）。 */
            List<String> itemNames,
            /** 存放辦公室。 */
            UUID officeId,
            /** true：只列出尚未存放到任何辦公室的資產。 */
            boolean noOffice,
            ReviewStatus reviewStatus
    ) {
        /** 是否至少有一個條件（批次修改／刪除時必須有條件，避免誤刪全部）。 */
        public boolean hasAnyCondition() {
            return keyword != null || assetCode != null || itemName != null || techMission != null
                    || managerId != null || locationId != null || expiryStatus != null || purchasedFrom != null
                    || purchasedTo != null || expiresFrom != null || expiresTo != null || minQuantity != null
                    || (itemNames != null && !itemNames.isEmpty()) || officeId != null || noOffice
                    || reviewStatus != null;
        }

        public AssetQuery withReviewStatus(ReviewStatus status) {
            return new AssetQuery(keyword, assetCode, itemName, techMission, managerId, locationId, expiryStatus,
                    purchasedFrom, purchasedTo, expiresFrom, expiresTo, minQuantity, itemNames, officeId, noOffice, status);
        }
    }

    public enum ExportFormat { XLSX, CSV }

    /**
     * 匯出 ICDF 格式的 29 欄。ids 有值時只匯出那些資產；否則依審核狀態匯出，兩者都沒有時匯出全部。
     * format 未提供時為 XLSX。
     */
    public record ExportRequest(
            @Size(max = 5000, message = "At most 5000 assets per export")
            List<@NotNull UUID> ids,
            List<@NotNull ReviewStatus> reviewStatuses,
            ExportFormat format) {}

    /** 報銷：把資產改為「已報銷」並產生報銷清單。title 為報銷清單的標題，也用來當檔名。 */
    public record WriteOffRequest(
            @NotEmpty(message = "Select at least one asset")
            @Size(max = 1000, message = "At most 1000 assets per request")
            List<@NotNull @Valid WriteOffItem> items,
            @NotBlank(message = "Title is required")
            @Size(max = 200, message = "Title must be at most 200 characters")
            String title) {}

    /** quantity 小於資產數量時會拆分；未提供代表全部報銷。 */
    public record WriteOffItem(
            @NotNull(message = "Asset id is required")
            UUID id,
            @Positive(message = "Quantity must be greater than zero")
            Integer quantity,
            @NotBlank(message = "Reason is required")
            @Size(max = 500, message = "Reason must be at most 500 characters")
            String reason) {}

    public record IdsRequest(
            @NotEmpty(message = "Select at least one asset")
            @Size(max = 5000, message = "At most 5000 assets per request")
            List<@NotNull UUID> ids) {}

    /** 一次更新：status 為要處理的審核狀態（NEW 或 MODIFIED），ids 為使用者在畫面上確認過的資產。 */
    public record ApproveRequest(
            @NotNull(message = "Review status is required")
            ReviewStatus status,
            @NotEmpty(message = "Select at least one asset")
            @Size(max = 5000, message = "At most 5000 assets per request")
            List<@NotNull UUID> ids) {}

    /** skipped：狀態已改變或不存在而沒有處理的筆數。 */
    public record ReviewResult(int processed, int skipped) {}

    /** 每種審核狀態的資產筆數。 */
    public record ReviewSummary(Map<ReviewStatus, Long> counts) {}

    /**
     * 批次設定存放辦公室：office 為 null 代表清除。重複的 id 只處理一次。
     */
    public record AssignOfficeRequest(
            @NotEmpty(message = "Select at least one asset")
            @Size(max = 1000, message = "At most 1000 assets per request")
            List<@NotNull UUID> assetIds,
            OfficeTarget office) {}

    /**
     * updated：辦公室實際有變更的筆數；moved：其中原本在另一間辦公室的筆數；
     * unchanged：原本就在目標辦公室（或清除時本來就沒有）的筆數；skipped：不存在或已刪除的 id。
     */
    public record AssignOfficeResult(int updated, int moved, int unchanged, List<UUID> skipped) {}
}
