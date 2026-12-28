package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.AssetQuery;
import icdf.sndc.ims.asset.AssetDtos.AssetRequest;
import icdf.sndc.ims.asset.AssetDtos.AssetResponse;
import icdf.sndc.ims.common.ApiError;
import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.common.PageResponse;
import icdf.sndc.ims.common.TextNormalizer;
import icdf.sndc.ims.config.AppProperties;
import icdf.sndc.ims.location.LocationService;
import icdf.sndc.ims.manager.ManagerService;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class AssetService {

    /** 允許排序的欄位白名單：API 參數名稱 → Entity 屬性。 */
    private static final Map<String, String> SORTABLE = Map.of(
            "itemName", "itemName",
            "assetCode", "assetCode",
            "quantity", "quantity",
            "purchaseDate", "purchaseDate",
            "expectedExpiryDate", "expectedExpiryDate",
            "createdAt", "createdAt",
            "updatedAt", "updatedAt");

    /** 日期欄位接受的年份；早期資產可能在 2000 年以前購置。 */
    public static final int MIN_YEAR = 1900;
    public static final int MAX_YEAR = 2999;

    static final List<String> ACQUISITION_TYPES = List.of("當地採購", "國內採購");
    static final List<String> CURRENCIES = List.of("USD", "NTD");

    private final AssetRepository assetRepository;
    private final ManagerService managerService;
    private final LocationService locationService;
    private final AppProperties props;
    private final Clock clock;

    @PersistenceContext
    private EntityManager entityManager;

    /** 「即將到期」的天數範圍。 */
    public static final int EXPIRING_SOON_DAYS = 90;

    public AssetService(AssetRepository assetRepository, ManagerService managerService,
                        LocationService locationService, AppProperties props, Clock clock) {
        this.assetRepository = assetRepository;
        this.managerService = managerService;
        this.locationService = locationService;
        this.props = props;
        this.clock = clock;
    }

    /** 業務時區（APP_TIMEZONE）的今天（規格書第 7.7 節）。 */
    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private AssetResponse toResponse(Asset a) {
        return AssetResponse.from(a, today(), EXPIRING_SOON_DAYS);
    }

    /** 新增的資產一律為「新增」，等 ICDF 審核後再一次更新為「使用中」。 */
    @Transactional
    public AssetResponse create(AssetRequest req) {
        String code = requireText(req.assetCode(), "assetCode", "Asset code is required");
        requireComplete(req);
        claimCode(code, null);
        Asset asset = new Asset(code, requireText(req.itemName(), "itemName", "Item name is required"), 1);
        apply(asset, req);
        asset.resetReviewStatus(ReviewStatus.NEW);
        return toResponse(assetRepository.save(asset));
    }

    @Transactional(readOnly = true)
    public AssetResponse get(UUID id) {
        return toResponse(requireActive(id));
    }

    /** 取得未刪除的資產；不存在時回傳 empty（不丟例外，避免標記外層交易為 rollback-only）。 */
    @Transactional(readOnly = true)
    public java.util.Optional<AssetResponse> findActive(UUID id) {
        return assetRepository.findByIdAndDeletedAtIsNull(id).map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public PageResponse<AssetResponse> search(AssetQuery q, Integer page, Integer size, String sort) {
        return PageResponse.from(assetRepository.findAll(spec(q), pageable(page, size, sort)), this::toResponse);
    }

    /** 符合條件的紀錄筆數與數量合計（COUNT_QUERY；規格書第 7.2 節）。 */
    @Transactional(readOnly = true)
    public CountSummary countSummary(AssetQuery q) {
        Specification<Asset> spec = spec(q);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();

        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<Asset> countRoot = countQuery.from(Asset.class);
        countQuery.select(cb.count(countRoot)).where(spec.toPredicate(countRoot, countQuery, cb));
        long records = entityManager.createQuery(countQuery).getSingleResult();

        CriteriaQuery<Long> sumQuery = cb.createQuery(Long.class);
        Root<Asset> sumRoot = sumQuery.from(Asset.class);
        sumQuery.select(cb.coalesce(cb.sumAsLong(sumRoot.get("quantity")), 0L))
                .where(spec.toPredicate(sumRoot, sumQuery, cb));
        long total = entityManager.createQuery(sumQuery).getSingleResult();
        return new CountSummary(records, total);
    }

    @Transactional(readOnly = true)
    public List<DuplicateItem> duplicates() {
        return assetRepository.findDuplicates();
    }

    /** 由現有資產建立整筆取代用的請求（供 AI 助理的修改功能只覆寫指定欄位）。 */
    public static AssetRequest toRequest(AssetResponse a) {
        return new AssetRequest(a.assetCode(), a.itemName(), a.techMission(), a.acquisitionType(), a.condition(),
                a.category(), a.projectName(), a.unit(), a.fundingSource(), a.unitPrice(), a.specification(),
                a.currency(), a.exchangeRate(), a.purchaseDate(),
                a.location() == null ? null : a.location().id(),
                a.manager() == null ? null : a.manager().id(),
                a.plateNumber(), a.usefulLifeYears(), a.quantity(), a.postingDate(), a.expenseYear(),
                a.procurementNo(), a.scrapDate(), a.impairmentReason(), a.handoverPlace(), a.disposalMethod(),
                a.substituteService(), a.regionalProject(), a.description());
    }

    private Specification<Asset> spec(AssetQuery q) {
        if (q.purchasedFrom() != null && q.purchasedTo() != null && q.purchasedFrom().isAfter(q.purchasedTo())) {
            throw ApiException.invalidField("purchasedFrom", "purchasedFrom must not be after purchasedTo");
        }
        if (q.expiresFrom() != null && q.expiresTo() != null && q.expiresFrom().isAfter(q.expiresTo())) {
            throw ApiException.invalidField("expiresFrom", "expiresFrom must not be after expiresTo");
        }
        if (q.minQuantity() != null && q.minQuantity() < 1) {
            throw ApiException.invalidField("minQuantity", "minQuantity must be at least 1");
        }
        if (q.officeId() != null && q.noOffice()) {
            throw ApiException.invalidField("noOffice", "officeId and noOffice cannot be combined");
        }
        AssetQuery normalized = new AssetQuery(
                TextNormalizer.normalize(q.keyword()),
                TextNormalizer.normalize(q.assetCode()),
                TextNormalizer.normalize(q.itemName()),
                TextNormalizer.normalize(q.techMission()),
                q.managerId(),
                q.locationId(),
                q.expiryStatus(),
                q.purchasedFrom(),
                q.purchasedTo(),
                q.expiresFrom(),
                q.expiresTo(),
                q.minQuantity(),
                normalizeNames(q.itemNames()),
                q.officeId(),
                q.noOffice(),
                q.reviewStatus());
        return AssetSpecifications.matching(normalized, today(), EXPIRING_SOON_DAYS);
    }

    /** 名稱清單：正規化、去除空白與重複，最多 50 個；沒有任何名稱時為 null。 */
    static java.util.List<String> normalizeNames(java.util.List<String> names) {
        if (names == null) {
            return null;
        }
        java.util.List<String> out = names.stream().map(TextNormalizer::normalize)
                .filter(java.util.Objects::nonNull).distinct().limit(50).toList();
        return out.isEmpty() ? null : out;
    }

    /** 目前所有資產名稱（不含已刪除），提供給 AI 助理對應「椅子／chair」等說法；最多 300 個。 */
    @Transactional(readOnly = true)
    public java.util.List<String> distinctItemNames() {
        return assetRepository.findDistinctActiveItemNames(org.springframework.data.domain.PageRequest.of(0, 300));
    }

    /**
     * 修改資產。ICDF 檔案的欄位真的有變更時，「使用中」會改為「已修改」；「新增」維持新增；
     * 已報銷的資產必須先撤回報銷才能修改。
     */
    @Transactional
    public AssetResponse update(UUID id, AssetRequest req) {
        Asset asset = requireActive(id);
        if (asset.getReviewStatus() == ReviewStatus.DISPOSED) {
            throw new ApiException(HttpStatus.CONFLICT, "ASSET_DISPOSED",
                    "The asset has been written off; withdraw the write-off before editing");
        }
        requireNotBlanked(asset, req);
        List<Object> before = asset.officialValues();
        String code = requireText(req.assetCode(), "assetCode", "Asset code is required");
        if (!code.equals(asset.getOfficialCode())) {
            claimCode(code, id);
            asset.changeCode(code);
        }
        asset.setItemName(requireText(req.itemName(), "itemName", "Item name is required"));
        apply(asset, req);
        if (!before.equals(asset.officialValues())) {
            asset.markModified();
        }
        return toResponse(assetRepository.saveAndFlush(asset));
    }

    /** 只有「新增」（ICDF 還不知道的資產）可以直接刪除；其他一律走報銷。Soft Delete：只設定 deleted_at。 */
    @Transactional
    public void delete(UUID id) {
        Asset asset = requireActive(id);
        if (asset.getReviewStatus() != ReviewStatus.NEW) {
            throw new ApiException(HttpStatus.CONFLICT, "DELETE_NOT_ALLOWED",
                    "Only newly added assets can be deleted; use write-off instead");
        }
        asset.softDelete(Instant.now());
    }

    // ------------------------------------------------------------------

    private Asset requireActive(UUID id) {
        return assetRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> ApiException.notFound("Asset"));
    }

    /**
     * 確認編號可以使用。使用中的資產不可重複；若編號只被已刪除的紀錄占用，
     * 將那筆改為內部編號讓出來，否則刪掉重建時會一直顯示編號重複。
     */
    private void claimCode(String code, UUID selfId) {
        Asset holder = assetRepository.findByAssetCode(code).orElse(null);
        if (holder == null || holder.getId().equals(selfId)) {
            return;
        }
        if (!holder.isDeleted()) {
            throw ApiException.conflict("ASSET_CODE_DUPLICATE", "Asset code already exists", "assetCode");
        }
        holder.setAssetCode(assetRepository.nextInternalCode(code, "D"));
        assetRepository.saveAndFlush(holder);
    }

    /** 手動新增時的必填欄位。其餘（車牌號碼、支帳年度、使用年限、備註等）可以留空。 */
    private static void requireComplete(AssetRequest req) {
        Map<String, Object> required = requiredValues(req);
        List<ApiError.FieldDetail> missing = required.entrySet().stream().filter(e -> isBlank(e.getValue()))
                .map(e -> new ApiError.FieldDetail(e.getKey(), "This field is required")).toList();
        throwIfAny(missing);
        requireOneOf(req.acquisitionType(), ACQUISITION_TYPES, "acquisitionType");
        requireOneOf(req.currency(), CURRENCIES, "currency");
    }

    /** 修改時：原本有值的必填欄位不可清空；匯入時就缺少的欄位可以維持空白。 */
    private static void requireNotBlanked(Asset asset, AssetRequest req) {
        Map<String, Object> current = requiredValues(toRequest(AssetResponse.from(asset, LocalDate.EPOCH, 0)));
        Map<String, Object> next = requiredValues(req);
        throwIfAny(current.entrySet().stream()
                .filter(e -> !isBlank(e.getValue()) && isBlank(next.get(e.getKey())))
                .map(e -> new ApiError.FieldDetail(e.getKey(), "This field is required")).toList());
        if (!Objects.equals(asset.getAcquisitionType(), TextNormalizer.normalize(req.acquisitionType()))) {
            requireOneOf(req.acquisitionType(), ACQUISITION_TYPES, "acquisitionType");
        }
        if (!Objects.equals(asset.getCurrency(), TextNormalizer.normalize(req.currency()))) {
            requireOneOf(req.currency(), CURRENCIES, "currency");
        }
    }

    private static Map<String, Object> requiredValues(AssetRequest r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("techMission", r.techMission());
        m.put("acquisitionType", r.acquisitionType());
        m.put("condition", r.condition());
        m.put("category", r.category());
        m.put("projectName", r.projectName());
        m.put("unit", r.unit());
        m.put("fundingSource", r.fundingSource());
        m.put("unitPrice", r.unitPrice());
        m.put("specification", r.specification());
        m.put("currency", r.currency());
        m.put("exchangeRate", r.exchangeRate());
        m.put("purchaseDate", r.purchaseDate());
        m.put("locationId", r.locationId());
        m.put("managerId", r.managerId());
        m.put("postingDate", r.postingDate());
        m.put("substituteService", r.substituteService());
        m.put("regionalProject", r.regionalProject());
        return m;
    }

    private static boolean isBlank(Object v) {
        return v == null || (v instanceof String s && TextNormalizer.normalize(s) == null);
    }

    private static void throwIfAny(List<ApiError.FieldDetail> details) {
        if (!details.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Request validation failed", details);
        }
    }

    private static void requireOneOf(String raw, List<String> allowed, String field) {
        String v = TextNormalizer.normalize(raw);
        if (v != null && !allowed.contains(v)) {
            throw ApiException.invalidField(field, "Must be one of: " + String.join(", ", allowed));
        }
    }

    private static LocalDate checkedDate(LocalDate d, String field) {
        if (d != null && (d.getYear() < MIN_YEAR || d.getYear() > MAX_YEAR)) {
            throw ApiException.invalidField(field, "Year must be between " + MIN_YEAR + " and " + MAX_YEAR);
        }
        return d;
    }

    private void apply(Asset asset, AssetRequest req) {
        asset.setTechMission(TextNormalizer.normalize(req.techMission()));
        asset.setAcquisitionType(TextNormalizer.normalize(req.acquisitionType()));
        asset.setCondition(TextNormalizer.normalize(req.condition()));
        asset.setCategory(TextNormalizer.normalize(req.category()));
        asset.setProjectName(TextNormalizer.normalize(req.projectName()));
        asset.setUnit(TextNormalizer.normalize(req.unit()));
        asset.setFundingSource(TextNormalizer.normalize(req.fundingSource()));
        asset.setUnitPrice(req.unitPrice());
        asset.setSpecification(TextNormalizer.normalize(req.specification()));
        asset.setCurrency(TextNormalizer.normalize(req.currency()));
        asset.setExchangeRate(req.exchangeRate());
        asset.setPurchaseDate(checkedDate(req.purchaseDate(), "purchaseDate"));
        asset.setLocation(req.locationId() == null ? null : locationService.requireForField(req.locationId(), "locationId"));
        asset.setManager(req.managerId() == null ? null : managerService.requireForField(req.managerId(), "managerId"));
        asset.setPlateNumber(TextNormalizer.normalize(req.plateNumber()));
        asset.setUsefulLifeYears(req.usefulLifeYears());
        asset.setExpectedExpiryDate(ExpiryCalculator.expectedExpiryDate(req.purchaseDate(), req.usefulLifeYears()));
        asset.setQuantity(req.quantity() == null ? 1 : req.quantity());
        asset.setPostingDate(checkedDate(req.postingDate(), "postingDate"));
        asset.setExpenseYear(TextNormalizer.normalize(req.expenseYear()));
        asset.setProcurementNo(TextNormalizer.normalize(req.procurementNo()));
        asset.setScrapDate(checkedDate(req.scrapDate(), "scrapDate"));
        asset.setImpairmentReason(TextNormalizer.normalize(req.impairmentReason()));
        asset.setHandoverPlace(TextNormalizer.normalize(req.handoverPlace()));
        asset.setDisposalMethod(TextNormalizer.normalize(req.disposalMethod()));
        asset.setSubstituteService(req.substituteService());
        asset.setRegionalProject(req.regionalProject());
        asset.setDescription(TextNormalizer.normalize(req.description()));
    }

    private static String requireText(String raw, String field, String message) {
        String v = TextNormalizer.normalize(raw);
        if (v == null) {
            throw ApiException.invalidField(field, message);
        }
        return v;
    }

    private Pageable pageable(Integer page, Integer size, String sort) {
        int p = page == null ? 0 : page;
        int s = size == null ? props.paging().defaultSize() : size;
        if (p < 0) {
            throw ApiException.invalidField("page", "Page must be zero or greater");
        }
        if (s < 1 || s > props.paging().maxSize()) {
            throw ApiException.invalidField("size", "Size must be between 1 and " + props.paging().maxSize());
        }
        return PageRequest.of(p, s, parseSort(sort));
    }

    /** sort 格式：「欄位,asc|desc」，例如 itemName,asc。預設依品項名稱排序。 */
    static Sort parseSort(String sort) {
        Sort tieBreaker = Sort.by(Sort.Direction.ASC, "assetCode");
        if (sort == null || sort.isBlank()) {
            return Sort.by(Sort.Direction.ASC, "itemName").and(tieBreaker);
        }
        String[] parts = sort.split(",");
        String property = SORTABLE.get(parts[0].trim());
        if (property == null || parts.length > 2) {
            throw ApiException.invalidField("sort", "Unsupported sort field");
        }
        Sort.Direction dir = Sort.Direction.ASC;
        if (parts.length == 2) {
            dir = Sort.Direction.fromOptionalString(parts[1].trim())
                    .orElseThrow(() -> ApiException.invalidField("sort", "Sort direction must be asc or desc"));
        }
        Sort primary = Sort.by(dir, property);
        return "assetCode".equals(property) ? primary : primary.and(tieBreaker);
    }
}
