package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetImportDtos.ImportError;
import icdf.sndc.ims.asset.AssetImportDtos.ImportPreview;
import icdf.sndc.ims.asset.AssetImportDtos.ImportResult;
import icdf.sndc.ims.asset.AssetImportDtos.PendingChange;
import icdf.sndc.ims.asset.AssetSheetReader.RawRow;
import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.image.AssetImageRepository;
import icdf.sndc.ims.location.Location;
import icdf.sndc.ims.location.LocationRepository;
import icdf.sndc.ims.manager.Manager;
import icdf.sndc.ims.manager.ManagerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 匯入 ICDF 資產檔。檔案包含所有資產，因此匯入是完整覆蓋：
 * <ol>
 *   <li>preview：讀檔、逐列驗證、比對既有資料；不寫入資料庫。</li>
 *   <li>confirm：在同一個交易中寫入；任一筆失敗則整批不寫入。</li>
 * </ol>
 * 以財產編號比對：29 欄全部以檔案為準（檔案空白就清空），狀態改為「使用中」；
 * 照片與存放位置是軟體自用資料，會保留。檔案中沒有的本地資產會移除（Soft Delete）。
 */
@Service
public class AssetImportService {

    static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private static final int MAX_REPORTED = 200;
    private static final Pattern DATE = Pattern.compile("^(\\d{2,4})[/.\\-年](\\d{1,2})[/.\\-月](\\d{1,2})日?(?:[T ].*)?$");
    private static final Pattern COMPACT_DATE = Pattern.compile("^((?:19|2\\d)\\d{2})(\\d{2})(\\d{2})$");

    /** 已驗證的一列；文字皆已正規化。 */
    record ImportRow(String assetCode, String itemName, String techMission, String acquisitionType, String condition,
                     String category, String projectName, String unit, String fundingSource, BigDecimal unitPrice,
                     String specification, String currency, BigDecimal exchangeRate, LocalDate purchaseDate,
                     String location, String custodian, String plateNumber, BigDecimal usefulLifeYears, int quantity,
                     LocalDate postingDate, String expenseYear, String procurementNo, LocalDate scrapDate,
                     String impairmentReason, String handoverPlace, String disposalMethod, Boolean substituteService,
                     Boolean regionalProject, String remarks) {}

    private final AssetRepository assets;
    private final AssetImageRepository images;
    private final LocationRepository locations;
    private final ManagerRepository managers;
    private final ImportSessionStore sessions;

    public AssetImportService(AssetRepository assets, AssetImageRepository images, LocationRepository locations,
                              ManagerRepository managers, ImportSessionStore sessions) {
        this.assets = assets;
        this.images = images;
        this.locations = locations;
        this.managers = managers;
        this.sessions = sessions;
    }

    // ==================================================================
    // 預覽
    // ==================================================================

    @Transactional(readOnly = true)
    public ImportPreview preview(UUID userId, String fileName, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ApiException.invalidField("file", "File is empty");
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw ApiException.invalidField("file", "File must be at most 10 MB");
        }
        AssetSheetReader.Result read = AssetSheetReader.read(bytes);
        List<ImportError> errors = new ArrayList<>();
        read.fileErrors().forEach(m -> errors.add(new ImportError(null, null, null, m)));

        List<ImportRow> rows = new ArrayList<>();
        Map<String, RawRow> seen = new HashMap<>();
        for (RawRow raw : read.rows()) {
            List<String> problems = new ArrayList<>();
            ImportRow row = validate(raw, problems);
            String code = raw.get(OfficialColumn.CODE);
            if (code != null) {
                RawRow first = seen.putIfAbsent(code, raw);
                if (first != null) {
                    problems.add("財產編號重複（與「" + first.sheet() + "」第 " + first.rowNumber() + " 列相同）");
                }
            }
            if (problems.isEmpty()) {
                rows.add(row);
            } else {
                problems.forEach(p -> errors.add(new ImportError(raw.sheet(), raw.rowNumber(), code, p)));
            }
        }
        // 只有表頭的檔案不可匯入，否則完整覆蓋會把本地資料全部移除
        if (read.rows().isEmpty() && errors.isEmpty()) {
            errors.add(new ImportError(null, null, null, "檔案中沒有任何資產資料列。"));
        }

        List<Asset> active = assets.findByDeletedAtIsNull();
        Set<String> codesInFile = seen.keySet();
        Set<String> localCodes = active.stream().map(Asset::getAssetCode).collect(Collectors.toSet());
        int update = (int) rows.stream().filter(r -> localCodes.contains(r.assetCode())).count();
        List<UUID> removed = active.stream().filter(a -> !codesInFile.contains(a.getAssetCode()))
                .map(Asset::getId).toList();
        int removedWithPhotos = removed.isEmpty() ? 0 : (int) images.findByAssetIdInOrderByCreatedAtAsc(removed).stream()
                .map(i -> i.getAsset().getId()).distinct().count();
        List<PendingChange> pending = pending(active);

        List<String> newLocations = distinct(rows, ImportRow::location).stream()
                .filter(n -> locations.findByName(n).isEmpty()).toList();
        List<String> newCustodians = distinct(rows, ImportRow::custodian).stream()
                .filter(n -> managers.findByDisplayName(n).isEmpty()).toList();

        UUID token = null;
        Instant expiresAt = null;
        if (errors.isEmpty()) {
            ImportSessionStore.Session s = sessions.create(userId, rows);
            token = s.token();
            expiresAt = s.expiresAt();
        }
        return new ImportPreview(token, fileName, read.rows().size(), rows.size() - update, update,
                removed.size(), removedWithPhotos,
                pending.size(), pending.stream().limit(MAX_REPORTED).toList(), newLocations, newCustodians,
                errors.size(), errors.stream().limit(MAX_REPORTED).toList(), expiresAt);
    }

    private static List<PendingChange> pending(Collection<Asset> active) {
        return active.stream().filter(a -> a.getReviewStatus() != ReviewStatus.IN_USE)
                .map(a -> new PendingChange(a.getOfficialCode(), a.getItemName(), a.getReviewStatus())).toList();
    }

    private static ImportRow validate(RawRow raw, List<String> problems) {
        return new ImportRow(
                text(raw, OfficialColumn.CODE, 64, true, problems),
                text(raw, OfficialColumn.NAME, 200, true, problems),
                text(raw, OfficialColumn.MISSION, 100, false, problems),
                text(raw, OfficialColumn.ACQUISITION, 100, false, problems),
                text(raw, OfficialColumn.CONDITION, 100, false, problems),
                text(raw, OfficialColumn.CATEGORY, 100, false, problems),
                text(raw, OfficialColumn.PROJECT, 200, false, problems),
                text(raw, OfficialColumn.UNIT, 20, false, problems),
                text(raw, OfficialColumn.FUNDING, 100, false, problems),
                number(raw, OfficialColumn.UNIT_PRICE, 2, 14, false, problems),
                text(raw, OfficialColumn.SPEC, 2000, false, problems),
                text(raw, OfficialColumn.CURRENCY, 10, false, problems),
                number(raw, OfficialColumn.EXCHANGE_RATE, 6, 10, true, problems),
                date(raw, OfficialColumn.PURCHASE_DATE, problems),
                text(raw, OfficialColumn.LOCATION, 100, false, problems),
                text(raw, OfficialColumn.CUSTODIAN, 100, false, problems),
                text(raw, OfficialColumn.PLATE, 50, false, problems),
                number(raw, OfficialColumn.LIFE, 1, 3, true, problems),
                quantity(raw, problems),
                date(raw, OfficialColumn.POSTING_DATE, problems),
                text(raw, OfficialColumn.EXPENSE_YEAR, 20, false, problems),
                text(raw, OfficialColumn.PROCUREMENT_NO, 100, false, problems),
                date(raw, OfficialColumn.SCRAP_DATE, problems),
                text(raw, OfficialColumn.IMPAIRMENT_REASON, 500, false, problems),
                text(raw, OfficialColumn.HANDOVER_PLACE, 200, false, problems),
                text(raw, OfficialColumn.DISPOSAL_METHOD, 200, false, problems),
                yesNo(raw, OfficialColumn.SUBSTITUTE_SERVICE, problems),
                yesNo(raw, OfficialColumn.REGIONAL_PROJECT, problems),
                text(raw, OfficialColumn.REMARKS, 2000, false, problems));
    }

    private static String text(RawRow raw, OfficialColumn c, int max, boolean required, List<String> problems) {
        String v = raw.get(c);
        if (v == null) {
            if (required) problems.add("缺少" + c.header());
            return null;
        }
        if (v.length() > max) {
            problems.add(c.header() + "最多 " + max + " 個字");
        }
        return v;
    }

    private static int quantity(RawRow raw, List<String> problems) {
        String v = raw.get(OfficialColumn.QUANTITY);
        if (v == null) {
            return 1;
        }
        try {
            int n = new BigDecimal(v.replace(",", "")).intValueExact();
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException | ArithmeticException e) {
            // 於下方統一回報
        }
        problems.add("數量「" + v + "」需為 1 以上的整數");
        return 1;
    }

    /** 金額、匯率、年限。positive 為 true 時，0 視為未填。 */
    private static BigDecimal number(RawRow raw, OfficialColumn c, int scale, int maxIntegerDigits, boolean positive,
                                     List<String> problems) {
        String s = raw.get(c);
        if (s == null) return null;
        String cleaned = s.replace(",", "").replace("NT$", "").replace("US$", "").replace("$", "").strip();
        if (c == OfficialColumn.LIFE && cleaned.endsWith("年")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).strip();
        }
        if (cleaned.isEmpty() || cleaned.equals("-")) return null;
        try {
            BigDecimal v = new BigDecimal(cleaned).setScale(scale, RoundingMode.HALF_UP);
            if (v.signum() < 0) {
                problems.add(c.header() + "不可為負數");
            } else if (v.precision() - v.scale() > maxIntegerDigits) {
                problems.add(c.header() + "「" + s + "」數字過大");
            }
            return positive && v.signum() == 0 ? null : v;
        } catch (NumberFormatException e) {
            problems.add(c.header() + "「" + s + "」不是數字");
            return null;
        }
    }

    /** 接受 2026-01-25、2026/1/25、2026年1月25日、20260125 與民國年（115/1/25）。 */
    private static LocalDate date(RawRow raw, OfficialColumn c, List<String> problems) {
        String v = raw.get(c);
        if (v == null || v.equals("-")) return null;
        Matcher m = DATE.matcher(v);
        if (!m.matches()) {
            m = COMPACT_DATE.matcher(v);
        }
        if (m.matches()) {
            int year = Integer.parseInt(m.group(1));
            if (year < 1000) {
                year += 1911;
            }
            if (year >= AssetService.MIN_YEAR && year <= AssetService.MAX_YEAR) {
                try {
                    return LocalDate.of(year, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
                } catch (DateTimeException e) {
                    // 例如 2 月 30 日，於下方統一回報
                }
            }
        }
        problems.add(c.header() + "「" + v + "」不正確，請用 2026-01-25");
        return null;
    }

    private static Boolean yesNo(RawRow raw, OfficialColumn c, List<String> problems) {
        String v = raw.get(c);
        if (v == null) return null;
        switch (v.toUpperCase(Locale.ROOT)) {
            case "是", "Y", "YES", "TRUE", "1", "V" -> {
                return true;
            }
            case "否", "N", "NO", "FALSE", "0", "-" -> {
                return false;
            }
            default -> {
                problems.add(c.header() + "「" + v + "」需為「是」或「否」");
                return null;
            }
        }
    }

    private static Set<String> distinct(List<ImportRow> rows, Function<ImportRow, String> f) {
        return rows.stream().map(f).filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    // ==================================================================
    // 確認寫入
    // ==================================================================

    @Transactional
    public ImportResult confirm(UUID userId, UUID token, boolean overwritePending) {
        if (sessions.peek(token, userId).isEmpty()) {
            throw notFound();
        }
        List<Asset> active = assets.findByDeletedAtIsNull();
        // 確認當下再檢查一次：預覽之後也可能有人新增或修改資產
        int pending = pending(active).size();
        if (pending > 0 && !overwritePending) {
            throw new ApiException(HttpStatus.CONFLICT, "PENDING_LOCAL_CHANGES",
                    pending + " local change(s) have not been reviewed and would be overwritten");
        }
        List<ImportRow> rows = sessions.take(token, userId).orElseThrow(AssetImportService::notFound).rows();

        Map<String, Asset> existing = new HashMap<>();
        assets.findByAssetCodeIn(rows.stream().map(ImportRow::assetCode).toList())
                .forEach(a -> existing.put(a.getAssetCode(), a));
        Map<String, Location> locationCache = new HashMap<>();
        Map<String, Manager> managerCache = new HashMap<>();
        Set<UUID> kept = new LinkedHashSet<>();

        int created = 0, updated = 0;
        List<Asset> toSave = new ArrayList<>();
        for (ImportRow r : rows) {
            Asset a = existing.get(r.assetCode());
            if (a == null) {
                a = new Asset(r.assetCode(), r.itemName(), r.quantity());
                created++;
            } else if (a.isDeleted()) {
                a.restore();
                created++;
            } else {
                updated++;
            }
            if (a.getId() != null) {
                kept.add(a.getId());
            }
            overwrite(a, r, locationCache, managerCache);
            toSave.add(a);
        }
        Instant now = Instant.now();
        int removed = 0;
        for (Asset a : active) {
            if (!kept.contains(a.getId())) {
                a.softDelete(now);
                removed++;
            }
        }
        assets.saveAll(toSave);
        assets.flush();
        return new ImportResult(created, updated, removed);
    }

    private void overwrite(Asset a, ImportRow r, Map<String, Location> locationCache, Map<String, Manager> managerCache) {
        a.setItemName(r.itemName());
        a.setTechMission(r.techMission());
        a.setAcquisitionType(r.acquisitionType());
        a.setCondition(r.condition());
        a.setCategory(r.category());
        a.setProjectName(r.projectName());
        a.setUnit(r.unit());
        a.setFundingSource(r.fundingSource());
        a.setUnitPrice(r.unitPrice());
        a.setSpecification(r.specification());
        a.setCurrency(r.currency());
        a.setExchangeRate(r.exchangeRate());
        a.setPurchaseDate(r.purchaseDate());
        a.setLocation(r.location() == null ? null : locationCache.computeIfAbsent(r.location(),
                n -> locations.findByName(n).orElseGet(() -> locations.save(new Location(n, null)))));
        a.setManager(r.custodian() == null ? null : managerCache.computeIfAbsent(r.custodian(),
                n -> managers.findByDisplayName(n).orElseGet(() -> managers.save(new Manager(n, null)))));
        a.setPlateNumber(r.plateNumber());
        a.setUsefulLifeYears(r.usefulLifeYears());
        a.setExpectedExpiryDate(ExpiryCalculator.expectedExpiryDate(r.purchaseDate(), r.usefulLifeYears()));
        a.setQuantity(r.quantity());
        a.setPostingDate(r.postingDate());
        a.setExpenseYear(r.expenseYear());
        a.setProcurementNo(r.procurementNo());
        a.setScrapDate(r.scrapDate());
        a.setImpairmentReason(r.impairmentReason());
        a.setHandoverPlace(r.handoverPlace());
        a.setDisposalMethod(r.disposalMethod());
        a.setSubstituteService(r.substituteService());
        a.setRegionalProject(r.regionalProject());
        a.setDescription(r.remarks());
        a.resetReviewStatus(ReviewStatus.IN_USE);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "IMPORT_NOT_FOUND",
                "The import preview does not exist, has expired, or belongs to another user");
    }

    public void discard(UUID userId, UUID token) {
        sessions.discard(token, userId);
    }
}
