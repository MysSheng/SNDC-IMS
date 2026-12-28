package icdf.sndc.ims.asset;

import icdf.sndc.ims.common.BaseEntity;
import icdf.sndc.ims.location.Location;
import icdf.sndc.ims.manager.Manager;
import icdf.sndc.ims.office.Office;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

/**
 * 一筆 Asset 對應 ICDF 資產檔的一列（29 欄），另外加上軟體自用的審核狀態、存放辦公室與照片。
 * manager 在介面上稱為「保管人」，location 為檔案中的「放置地點」，office 為軟體自用的「存放位置」。
 */
@Entity
@Table(name = "assets")
public class Asset extends BaseEntity {

    /** 財產編號；拆分報銷的紀錄會加上內部字尾，對外請用 {@link #getOfficialCode()}。 */
    @Column(name = "asset_code", nullable = false, unique = true, length = 80)
    private String assetCode;

    @Column(name = "item_name", nullable = false, length = 200)
    private String itemName;

    /** 駐團名稱。 */
    @Column(name = "tech_mission", length = 100)
    private String techMission;

    /** 類型：當地採購／國內採購。 */
    @Column(name = "acquisition_type", length = 100)
    private String acquisitionType;

    /** 狀態（ICDF 檔案的欄位，例如「正常」）；與審核狀態無關。 */
    @Column(name = "asset_condition", length = 100)
    private String condition;

    /** 類別。 */
    @Column(length = 100)
    private String category;

    /** 計畫別。 */
    @Column(name = "project_name", length = 200)
    private String projectName;

    @Column(length = 20)
    private String unit;

    @Column(name = "funding_source", length = 100)
    private String fundingSource;

    @Column(name = "unit_price", precision = 16, scale = 2)
    private BigDecimal unitPrice;

    @Column(length = 2000)
    private String specification;

    /** 幣別：USD／NTD。 */
    @Column(length = 10)
    private String currency;

    @Column(name = "exchange_rate", precision = 16, scale = 6)
    private BigDecimal exchangeRate;

    @Column(name = "purchase_date")
    private LocalDate purchaseDate;

    /** 放置地點。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "location_id")
    private Location location;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "manager_id")
    private Manager manager;

    @Column(name = "plate_number", length = 50)
    private String plateNumber;

    @Column(name = "useful_life_years", precision = 4, scale = 1)
    private BigDecimal usefulLifeYears;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(name = "posting_date")
    private LocalDate postingDate;

    /** 支帳年度；檔案可能是民國年或西元年，因此保留原文字。 */
    @Column(name = "expense_year", length = 20)
    private String expenseYear;

    @Column(name = "procurement_no", length = 100)
    private String procurementNo;

    @Column(name = "scrap_date")
    private LocalDate scrapDate;

    /** 減損原因；報銷時填入報廢原因。 */
    @Column(name = "impairment_reason", length = 500)
    private String impairmentReason;

    @Column(name = "handover_place", length = 200)
    private String handoverPlace;

    /** 處裡方式（ICDF 檔案原字）。 */
    @Column(name = "disposal_method", length = 200)
    private String disposalMethod;

    @Column(name = "substitute_service")
    private Boolean substituteService;

    @Column(name = "regional_project")
    private Boolean regionalProject;

    /** 備註。 */
    @Column(length = 2000)
    private String description;

    // ---------------- 軟體自用（不匯出） ----------------

    /** 存放辦公室（智慧導航平面圖上的房間）；只由 PUT /assets/office 修改，表單與匯入不會變更。 */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "office_id")
    private Office office;

    /** 預計到期日：由 Service 在每次儲存時依購買日期與使用年限重新計算，不由 API 直接寫入。 */
    @Column(name = "expected_expiry_date")
    private LocalDate expectedExpiryDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "review_status", nullable = false, length = 20)
    private ReviewStatus reviewStatus = ReviewStatus.IN_USE;

    @Enumerated(EnumType.STRING)
    @Column(name = "status_before_disposal", length = 20)
    private ReviewStatus statusBeforeDisposal;

    @Column(name = "reason_before_disposal", length = 500)
    private String reasonBeforeDisposal;

    @Column(name = "split_from_code", length = 80)
    private String splitFromCode;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    protected Asset() {}

    public Asset(String assetCode, String itemName, int quantity) {
        this.assetCode = assetCode;
        this.itemName = itemName;
        this.quantity = quantity;
    }

    public void softDelete(Instant when) {
        this.deletedAt = when;
    }

    /** 匯入時遇到已刪除的同編號資產：恢復並以檔案內容更新。 */
    void restore() {
        this.deletedAt = null;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    // ---------------- 審核狀態 ----------------

    /** ICDF 檔案的欄位有變更時呼叫：「新增」維持新增，其他改為「已修改」。 */
    void markModified() {
        if (reviewStatus == ReviewStatus.IN_USE) {
            reviewStatus = ReviewStatus.MODIFIED;
        }
    }

    /** 改為已報銷，並記住原本的審核狀態與減損原因供撤回使用；呼叫前須確認尚未報銷。 */
    void dispose(String reason) {
        statusBeforeDisposal = reviewStatus;
        reasonBeforeDisposal = impairmentReason;
        reviewStatus = ReviewStatus.DISPOSED;
        impairmentReason = reason;
    }

    /** 撤回報銷，恢復報銷前的審核狀態與減損原因。 */
    void withdrawDisposal() {
        reviewStatus = statusBeforeDisposal == null ? ReviewStatus.IN_USE : statusBeforeDisposal;
        impairmentReason = reasonBeforeDisposal;
        clearDisposalMemory();
    }

    /** 設為指定狀態並清除撤回報銷用的紀錄（新增、審核通過、匯入覆蓋時使用）。 */
    void resetReviewStatus(ReviewStatus status) {
        reviewStatus = status;
        clearDisposalMemory();
    }

    private void clearDisposalMemory() {
        statusBeforeDisposal = null;
        reasonBeforeDisposal = null;
    }

    /** 拆出 count 個成為另一筆紀錄（其餘欄位相同）；原紀錄的數量減少。 */
    Asset splitOff(int count, String internalCode) {
        Asset part = new Asset(internalCode, itemName, count);
        part.splitFromCode = getOfficialCode();
        part.techMission = techMission;
        part.acquisitionType = acquisitionType;
        part.condition = condition;
        part.category = category;
        part.projectName = projectName;
        part.unit = unit;
        part.fundingSource = fundingSource;
        part.unitPrice = unitPrice;
        part.specification = specification;
        part.currency = currency;
        part.exchangeRate = exchangeRate;
        part.purchaseDate = purchaseDate;
        part.location = location;
        part.manager = manager;
        part.plateNumber = plateNumber;
        part.usefulLifeYears = usefulLifeYears;
        part.postingDate = postingDate;
        part.expenseYear = expenseYear;
        part.procurementNo = procurementNo;
        part.scrapDate = scrapDate;
        part.impairmentReason = impairmentReason;
        part.handoverPlace = handoverPlace;
        part.disposalMethod = disposalMethod;
        part.substituteService = substituteService;
        part.regionalProject = regionalProject;
        part.description = description;
        part.office = office;
        part.expectedExpiryDate = expectedExpiryDate;
        part.reviewStatus = reviewStatus;
        quantity -= count;
        return part;
    }

    /** 使用者修改財產編號：拆分紀錄改編號後就成為獨立的資產。 */
    void changeCode(String code) {
        assetCode = code;
        splitFromCode = null;
    }

    /** ICDF 檔案中所有欄位目前的值，用來判斷表單儲存時是否真的有變更。 */
    List<Object> officialValues() {
        return Arrays.asList(techMission, acquisitionType, condition, category, assetCode, itemName, projectName, unit,
                fundingSource, plain(unitPrice), specification, currency, plain(exchangeRate), purchaseDate,
                location == null ? null : location.getId(), manager == null ? null : manager.getId(), plateNumber,
                plain(usefulLifeYears), quantity, postingDate, expenseYear, procurementNo, scrapDate, impairmentReason,
                handoverPlace, disposalMethod, substituteService, regionalProject, description);
    }

    /** 5 與 5.00 視為相同的值。 */
    private static String plain(BigDecimal v) {
        return v == null ? null : v.stripTrailingZeros().toPlainString();
    }

    /** ICDF 認得的財產編號：拆分紀錄回傳原本的編號。 */
    public String getOfficialCode() {
        return splitFromCode != null ? splitFromCode : assetCode;
    }

    public String getAssetCode() { return assetCode; }
    public String getItemName() { return itemName; }
    public String getTechMission() { return techMission; }
    public String getAcquisitionType() { return acquisitionType; }
    public String getCondition() { return condition; }
    public String getCategory() { return category; }
    public String getProjectName() { return projectName; }
    public String getUnit() { return unit; }
    public String getFundingSource() { return fundingSource; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public String getSpecification() { return specification; }
    public String getCurrency() { return currency; }
    public BigDecimal getExchangeRate() { return exchangeRate; }
    public LocalDate getPurchaseDate() { return purchaseDate; }
    public Location getLocation() { return location; }
    public Manager getManager() { return manager; }
    public String getPlateNumber() { return plateNumber; }
    public BigDecimal getUsefulLifeYears() { return usefulLifeYears; }
    public int getQuantity() { return quantity; }
    public LocalDate getPostingDate() { return postingDate; }
    public String getExpenseYear() { return expenseYear; }
    public String getProcurementNo() { return procurementNo; }
    public LocalDate getScrapDate() { return scrapDate; }
    public String getImpairmentReason() { return impairmentReason; }
    public String getHandoverPlace() { return handoverPlace; }
    public String getDisposalMethod() { return disposalMethod; }
    public Boolean getSubstituteService() { return substituteService; }
    public Boolean getRegionalProject() { return regionalProject; }
    public String getDescription() { return description; }
    public Office getOffice() { return office; }
    public LocalDate getExpectedExpiryDate() { return expectedExpiryDate; }
    public ReviewStatus getReviewStatus() { return reviewStatus; }
    public String getSplitFromCode() { return splitFromCode; }
    public Instant getDeletedAt() { return deletedAt; }

    void setAssetCode(String v) { this.assetCode = v; }
    void setItemName(String v) { this.itemName = v; }
    void setTechMission(String v) { this.techMission = v; }
    void setAcquisitionType(String v) { this.acquisitionType = v; }
    void setCondition(String v) { this.condition = v; }
    void setCategory(String v) { this.category = v; }
    void setProjectName(String v) { this.projectName = v; }
    void setUnit(String v) { this.unit = v; }
    void setFundingSource(String v) { this.fundingSource = v; }
    void setUnitPrice(BigDecimal v) { this.unitPrice = v; }
    void setSpecification(String v) { this.specification = v; }
    void setCurrency(String v) { this.currency = v; }
    void setExchangeRate(BigDecimal v) { this.exchangeRate = v; }
    void setPurchaseDate(LocalDate v) { this.purchaseDate = v; }
    void setLocation(Location v) { this.location = v; }
    void setManager(Manager v) { this.manager = v; }
    void setPlateNumber(String v) { this.plateNumber = v; }
    void setUsefulLifeYears(BigDecimal v) { this.usefulLifeYears = v; }
    void setQuantity(int v) { this.quantity = v; }
    void setPostingDate(LocalDate v) { this.postingDate = v; }
    void setExpenseYear(String v) { this.expenseYear = v; }
    void setProcurementNo(String v) { this.procurementNo = v; }
    void setScrapDate(LocalDate v) { this.scrapDate = v; }
    void setImpairmentReason(String v) { this.impairmentReason = v; }
    void setHandoverPlace(String v) { this.handoverPlace = v; }
    void setDisposalMethod(String v) { this.disposalMethod = v; }
    void setSubstituteService(Boolean v) { this.substituteService = v; }
    void setRegionalProject(Boolean v) { this.regionalProject = v; }
    void setDescription(String v) { this.description = v; }
    void setOffice(Office v) { this.office = v; }
    void setExpectedExpiryDate(LocalDate v) { this.expectedExpiryDate = v; }
}
