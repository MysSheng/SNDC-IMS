package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.ExportFormat;
import icdf.sndc.ims.asset.AssetDtos.ExportRequest;
import icdf.sndc.ims.asset.AssetDtos.WriteOffRequest;
import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.common.TextNormalizer;
import icdf.sndc.ims.image.AssetImage;
import icdf.sndc.ims.image.AssetImageRepository;
import icdf.sndc.ims.image.ImageService;
import icdf.sndc.ims.image.ImageStorage;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 匯出：
 * <ul>
 *   <li>ICDF 資產檔：只有正式的 29 欄（.xlsx 或 .csv），不含照片、審核狀態與存放位置。</li>
 *   <li>照片 ZIP：同一份 .xlsx，加上以「財產編號_序號」命名的照片。</li>
 *   <li>報銷清單：編號、物品名稱、規格、地點、報廢原因；一個物品一列，不顯示數量。</li>
 * </ul>
 */
@Service
public class AssetExportService {

    public record ExportFile(String fileName, byte[] content) {}

    /** ZIP 內容；photos 為 ZIP 內的檔名 → 伺服器上的檔案。 */
    public record PhotoBundle(String fileName, ExportFile sheet, Map<String, Path> photos) {}

    private static final String[] WRITE_OFF_HEADER = {"編號", "物品名稱", "規格", "地點", "報廢原因"};
    private static final int[] WRITE_OFF_WIDTHS = {20, 24, 36, 20, 40};

    private final AssetRepository assets;
    private final AssetImageRepository images;
    private final ImageStorage storage;
    private final AssetReviewService review;
    private final Clock clock;

    public AssetExportService(AssetRepository assets, AssetImageRepository images, ImageStorage storage,
                              AssetReviewService review, Clock clock) {
        this.assets = assets;
        this.images = images;
        this.storage = storage;
        this.review = review;
        this.clock = clock;
    }

    // ==================================================================
    // ICDF 資產檔
    // ==================================================================

    @Transactional(readOnly = true)
    public ExportFile export(ExportRequest req) {
        List<Asset> list = select(req);
        return req.format() == ExportFormat.CSV
                ? new ExportFile(baseName() + ".csv", csv(list))
                : new ExportFile(baseName() + ".xlsx", workbook(list));
    }

    private String baseName() {
        return "資產清單_" + LocalDate.now(clock).toString().replace("-", "");
    }

    private List<Asset> select(ExportRequest req) {
        List<Asset> found;
        if (req.ids() != null && !req.ids().isEmpty()) {
            found = assets.findByIdInAndDeletedAtIsNull(new HashSet<>(req.ids()));
        } else {
            found = assets.findByDeletedAtIsNull();
        }
        if (req.reviewStatuses() != null && !req.reviewStatuses().isEmpty()) {
            found = found.stream().filter(a -> req.reviewStatuses().contains(a.getReviewStatus())).toList();
        }
        if (found.isEmpty()) {
            throw ApiException.notFound("Asset");
        }
        return found.stream().sorted(Comparator.comparing(Asset::getAssetCode)).toList();
    }

    /** 儲存格的值：String、BigDecimal、Integer、LocalDate 或 null。 */
    private static Object value(Asset a, OfficialColumn c) {
        return switch (c) {
            case MISSION -> a.getTechMission();
            case ACQUISITION -> a.getAcquisitionType();
            case CONDITION -> a.getCondition();
            case CATEGORY -> a.getCategory();
            case CODE -> a.getOfficialCode();
            case NAME -> a.getItemName();
            case PROJECT -> a.getProjectName();
            case UNIT -> a.getUnit();
            case FUNDING -> a.getFundingSource();
            case UNIT_PRICE -> a.getUnitPrice();
            case SPEC -> a.getSpecification();
            case CURRENCY -> a.getCurrency();
            case EXCHANGE_RATE -> a.getExchangeRate();
            case PURCHASE_DATE -> a.getPurchaseDate();
            case LOCATION -> a.getLocation() == null ? null : a.getLocation().getName();
            case CUSTODIAN -> a.getManager() == null ? null : a.getManager().getDisplayName();
            case PLATE -> a.getPlateNumber();
            case LIFE -> a.getUsefulLifeYears();
            case QUANTITY -> a.getQuantity();
            case POSTING_DATE -> a.getPostingDate();
            case EXPENSE_YEAR -> a.getExpenseYear();
            case PROCUREMENT_NO -> a.getProcurementNo();
            case SCRAP_DATE -> a.getScrapDate();
            case IMPAIRMENT_REASON -> a.getImpairmentReason();
            case HANDOVER_PLACE -> a.getHandoverPlace();
            case DISPOSAL_METHOD -> a.getDisposalMethod();
            case SUBSTITUTE_SERVICE -> yesNo(a.getSubstituteService());
            case REGIONAL_PROJECT -> yesNo(a.getRegionalProject());
            case REMARKS -> a.getDescription();
        };
    }

    private static String yesNo(Boolean b) {
        return b == null ? null : b ? "是" : "否";
    }

    private static byte[] workbook(List<Asset> list) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet sheet = wb.createSheet("工作表1");
            OfficialColumn[] cols = OfficialColumn.values();
            Row header = sheet.createRow(0);
            header.setHeightInPoints(24);
            for (OfficialColumn c : cols) {
                set(header, c.ordinal(), c.header(), st.header);
                sheet.setColumnWidth(c.ordinal(), c.width() * 256);
            }
            int r = 1;
            for (Asset a : list) {
                Row row = sheet.createRow(r++);
                for (OfficialColumn c : cols) {
                    Object v = value(a, c);
                    if (v instanceof LocalDate d) {
                        Cell cell = row.createCell(c.ordinal());
                        cell.setCellValue(d);
                        cell.setCellStyle(st.date);
                    } else if (v instanceof Number n) {
                        Cell cell = row.createCell(c.ordinal());
                        cell.setCellValue(n.doubleValue());
                        cell.setCellStyle(c == OfficialColumn.UNIT_PRICE ? st.money : st.number);
                    } else {
                        set(row, c.ordinal(), (String) v, st.text);
                    }
                }
            }
            sheet.createFreezePane(0, 1);
            sheet.setAutoFilter(new CellRangeAddress(0, r - 1, 0, cols.length - 1));
            sheet.setRepeatingRows(new CellRangeAddress(0, 0, -1, -1));
            landscape(sheet);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** UTF-8 加 BOM，Windows 的 Excel 直接開啟才不會變成亂碼。 */
    private static byte[] csv(List<Asset> list) {
        StringBuilder sb = new StringBuilder("\uFEFF");
        OfficialColumn[] cols = OfficialColumn.values();
        for (OfficialColumn c : cols) {
            sb.append(c.ordinal() == 0 ? "" : ",").append(c.header());
        }
        sb.append("\r\n");
        for (Asset a : list) {
            for (OfficialColumn c : cols) {
                sb.append(c.ordinal() == 0 ? "" : ",").append(csvField(value(a, c)));
            }
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csvField(Object v) {
        if (v == null) return "";
        String s = v instanceof BigDecimal d ? d.stripTrailingZeros().toPlainString() : v.toString();
        return s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")
                ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    // ==================================================================
    // 照片 ZIP
    // ==================================================================

    @Transactional(readOnly = true)
    public PhotoBundle photoBundle(ExportRequest req) {
        List<Asset> list = select(req);
        Map<UUID, List<AssetImage>> byAsset = images
                .findByAssetIdInOrderByCreatedAtAsc(list.stream().map(Asset::getId).toList()).stream()
                .collect(Collectors.groupingBy(i -> i.getAsset().getId()));
        Map<String, Path> photos = new LinkedHashMap<>();
        Map<String, Integer> next = new HashMap<>();   // 拆分的紀錄編號相同，序號接續
        for (Asset a : list) {
            String code = safeFileName(a.getOfficialCode());
            for (AssetImage i : byAsset.getOrDefault(a.getId(), List.of())) {
                int n = next.merge(code, 1, Integer::sum);
                photos.put(code + "_" + n + "." + ImageService.extension(i.getContentType()),
                        storage.resolve(i.getObjectKey()));
            }
        }
        return new PhotoBundle(baseName() + "_含照片.zip", new ExportFile(baseName() + ".xlsx", workbook(list)), photos);
    }

    public void writeZip(PhotoBundle bundle, OutputStream target) throws IOException {
        List<String> missing = new ArrayList<>();
        try (ZipOutputStream zip = new ZipOutputStream(target, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry(bundle.sheet().fileName()));
            zip.write(bundle.sheet().content());
            zip.closeEntry();
            for (Map.Entry<String, Path> e : bundle.photos().entrySet()) {
                if (!Files.isRegularFile(e.getValue())) {
                    missing.add(e.getKey());
                    continue;
                }
                zip.putNextEntry(new ZipEntry(e.getKey()));
                Files.copy(e.getValue(), zip);
                zip.closeEntry();
            }
            if (!missing.isEmpty()) {
                // 不默默略過：照片檔案遺失時在 ZIP 內列出
                zip.putNextEntry(new ZipEntry("缺少的照片.txt"));
                zip.write(("伺服器上找不到以下照片檔案：\r\n" + String.join("\r\n", missing)).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    // ==================================================================
    // 報銷清單
    // ==================================================================

    @Transactional
    public ExportFile writeOff(WriteOffRequest req) {
        String title = TextNormalizer.normalize(req.title());
        List<Asset> list = review.writeOff(req.items());
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Styles st = new Styles(wb);
            Sheet sheet = wb.createSheet("工作表1");
            int last = WRITE_OFF_HEADER.length - 1;
            Row top = sheet.createRow(0);
            top.setHeightInPoints(30);
            set(top, 0, title, st.title);
            sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, last));
            Row header = sheet.createRow(1);
            header.setHeightInPoints(22);
            for (int c = 0; c <= last; c++) {
                set(header, c, WRITE_OFF_HEADER[c], st.header);
                sheet.setColumnWidth(c, WRITE_OFF_WIDTHS[c] * 256);
            }
            int r = 2;
            for (Asset a : list) {
                // 一個物品一列：報銷 3 張椅子就列 3 列
                for (int n = 0; n < a.getQuantity(); n++) {
                    Row row = sheet.createRow(r++);
                    set(row, 0, a.getOfficialCode(), st.text);
                    set(row, 1, a.getItemName(), st.text);
                    set(row, 2, a.getSpecification(), st.text);
                    set(row, 3, a.getLocation() == null ? null : a.getLocation().getName(), st.text);
                    set(row, 4, a.getImpairmentReason(), st.text);
                }
            }
            sheet.createFreezePane(0, 2);
            sheet.setRepeatingRows(new CellRangeAddress(0, 1, -1, -1));
            landscape(sheet);
            wb.write(out);
            return new ExportFile(safeFileName(title) + ".xlsx", out.toByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ==================================================================
    // 共用
    // ==================================================================

    /** Windows 與 Android 檔名不允許的字元改為底線。 */
    static String safeFileName(String s) {
        String v = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceAll("[. ]+$", "");
        v = v.length() > 80 ? v.substring(0, 80) : v;
        return v.isEmpty() ? "_" : v;
    }

    private static void landscape(Sheet sheet) {
        PrintSetup ps = sheet.getPrintSetup();
        ps.setLandscape(true);
        ps.setPaperSize(PrintSetup.A4_PAPERSIZE);
        sheet.setFitToPage(true);
        ps.setFitWidth((short) 1);
        ps.setFitHeight((short) 0);
    }

    private static void set(Row r, int c, String v, CellStyle style) {
        Cell cell = r.createCell(c);
        if (v != null) {
            cell.setCellValue(v);   // 一律寫成文字儲存格，內容以「=」開頭也不會被當成公式
        }
        cell.setCellStyle(style);
    }

    private static final class Styles {
        final CellStyle title, header, text, number, money, date;

        Styles(XSSFWorkbook wb) {
            DataFormat fmt = wb.createDataFormat();
            Font bold = wb.createFont();
            bold.setBold(true);
            Font big = wb.createFont();
            big.setBold(true);
            big.setFontHeightInPoints((short) 14);

            title = wb.createCellStyle();
            title.setFont(big);
            title.setAlignment(HorizontalAlignment.CENTER);
            title.setVerticalAlignment(VerticalAlignment.CENTER);

            header = bordered(wb);
            header.setFont(bold);
            header.setAlignment(HorizontalAlignment.CENTER);
            header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);

            text = bordered(wb);
            text.setWrapText(true);
            text.setDataFormat(fmt.getFormat("@"));

            number = bordered(wb);
            number.setDataFormat(fmt.getFormat("General"));

            money = bordered(wb);
            money.setDataFormat(fmt.getFormat("#,##0.00"));

            date = bordered(wb);
            date.setAlignment(HorizontalAlignment.CENTER);
            date.setDataFormat(fmt.getFormat("yyyy-mm-dd"));
        }

        static CellStyle bordered(XSSFWorkbook wb) {
            CellStyle s = wb.createCellStyle();
            s.setBorderTop(BorderStyle.THIN);
            s.setBorderBottom(BorderStyle.THIN);
            s.setBorderLeft(BorderStyle.THIN);
            s.setBorderRight(BorderStyle.THIN);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            return s;
        }
    }
}
