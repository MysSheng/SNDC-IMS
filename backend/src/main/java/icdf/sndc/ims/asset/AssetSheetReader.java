package icdf.sndc.ims.asset;

import icdf.sndc.ims.common.TextNormalizer;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 讀取 ICDF 資產檔（.xlsx／.xls）或相同欄位的 CSV，轉成尚未驗證的資料列。
 *
 * <p>檔案為單層表頭，共 29 欄（見 {@link OfficialColumn}）。欄位依表頭文字對應，不依固定順序；
 * 缺少任何一欄都視為檔案不完整，因為匯入會完整覆蓋本地資料，少一欄就會把那一欄全部清空。
 * 沒有表頭的工作表（例如範例檔的工作表2、工作表3）會略過。
 *
 * <p>CSV 編碼可為 UTF-8（含 BOM）或 Excel 預設的 Big5（MS950）。
 */
final class AssetSheetReader {

    static final int MAX_DATA_ROWS = 5000;

    /** 一列原始資料：文字皆已正規化（NFKC、去頭尾空白、空字串為 null），尚未驗證。 */
    record RawRow(String sheet, int rowNumber, Map<OfficialColumn, String> values) {
        String get(OfficialColumn c) {
            return values.get(c);
        }
    }

    record Result(List<RawRow> rows, List<String> fileErrors) {}

    private AssetSheetReader() {}

    static Result read(byte[] bytes) {
        if (isSpreadsheet(bytes)) {
            return readWorkbook(bytes);
        }
        return readCsv(bytes);
    }

    // ------------------------------------------------------------------
    // Excel
    // ------------------------------------------------------------------

    private static boolean isSpreadsheet(byte[] b) {
        boolean zip = b.length >= 4 && b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4;
        boolean ole2 = b.length >= 8 && (b[0] & 0xFF) == 0xD0 && (b[1] & 0xFF) == 0xCF
                && (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0xE0;
        return zip || ole2;
    }

    private static Result readWorkbook(byte[] bytes) {
        List<String> errors = new ArrayList<>();
        List<RawRow> rows = new ArrayList<>();
        boolean anyHeader = false;
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            for (Sheet sheet : wb) {
                List<List<String>> table = new ArrayList<>();
                for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                    table.add(cells(sheet.getRow(r)));
                }
                TableResult t = parseTable(sheet.getSheetName(), table, rows);
                if (t.headerFound()) {
                    anyHeader = true;
                    errors.addAll(t.errors());
                }
                if (rows.size() > MAX_DATA_ROWS) {
                    break;
                }
            }
        } catch (IOException | RuntimeException e) {
            // POI 對損毀或加密的檔案會丟出各種 RuntimeException；不回傳內部訊息
            return new Result(List.of(), List.of("無法讀取 Excel 檔案，請確認檔案未損毀且沒有設定密碼。"));
        }
        if (!anyHeader) {
            errors.add("找不到表頭：需要有「財產編號」欄位的工作表。");
        }
        return finish(rows, errors);
    }

    private static List<String> cells(Row row) {
        List<String> out = new ArrayList<>();
        if (row == null || row.getLastCellNum() < 0) {
            return out;
        }
        for (int c = 0; c < row.getLastCellNum(); c++) {
            out.add(TextNormalizer.normalize(text(row.getCell(c))));
        }
        return out;
    }

    /** 公式儲存格使用快取的計算結果，不在伺服器上重新計算。 */
    private static String text(Cell cell) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        return switch (type) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue().toLocalDate().toString()
                    : BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            default -> null;
        };
    }

    // ------------------------------------------------------------------
    // CSV
    // ------------------------------------------------------------------

    private static Result readCsv(byte[] bytes) {
        String text = decode(bytes);
        List<List<String>> table = new ArrayList<>();
        for (List<String> r : parseCsv(text)) {
            table.add(r.stream().map(TextNormalizer::normalize).toList());
        }
        List<RawRow> rows = new ArrayList<>();
        TableResult t = parseTable("CSV", table, rows);
        List<String> errors = new ArrayList<>(t.errors());
        if (!t.headerFound()) {
            errors.add("找不到表頭：需要「財產編號」欄位。若是 Excel 檔，請直接上傳 .xlsx。");
        }
        return finish(rows, errors);
    }

    /** UTF-8（可含 BOM）優先；不是合法 UTF-8 時視為 Excel 在繁體中文 Windows 預設的 MS950（Big5）。 */
    static String decode(byte[] bytes) {
        int offset = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF ? 3 : 0;
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset))
                    .toString();
        } catch (CharacterCodingException e) {
            Charset big5 = Charset.isSupported("MS950") ? Charset.forName("MS950") : Charset.forName("Big5");
            return new String(bytes, big5);
        }
    }

    /** RFC 4180：逗號分隔、雙引號包住含逗號／換行的欄位、"" 代表一個雙引號。 */
    static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString());
                field.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                field.append(ch);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    // ------------------------------------------------------------------
    // 共用：把表格（每列為文字清單）轉成資料列
    // ------------------------------------------------------------------

    private record TableResult(boolean headerFound, List<String> errors) {}

    private static TableResult parseTable(String sheet, List<List<String>> table, List<RawRow> out) {
        Map<OfficialColumn, Integer> cols = null;
        for (int r = 0; r < table.size(); r++) {
            List<String> row = table.get(r);
            if (row.stream().allMatch(v -> v == null)) {
                continue;
            }
            if (cols == null) {
                if (row.stream().noneMatch(v -> OfficialColumn.CODE.header().equals(compact(v)))) {
                    continue;   // 表頭之前的標題或說明
                }
                cols = mapColumns(row);
                List<String> missing = new ArrayList<>();
                for (OfficialColumn c : OfficialColumn.values()) {
                    if (!cols.containsKey(c)) {
                        missing.add(c.header());
                    }
                }
                if (!missing.isEmpty()) {
                    return new TableResult(true, List.of("工作表「" + sheet + "」缺少欄位：" + String.join("、", missing)));
                }
                continue;
            }
            Map<OfficialColumn, String> values = new EnumMap<>(OfficialColumn.class);
            for (Map.Entry<OfficialColumn, Integer> e : cols.entrySet()) {
                String v = at(row, e.getValue());
                if (v != null) {
                    values.put(e.getKey(), v);
                }
            }
            if (values.isEmpty()) {
                continue;
            }
            if (out.size() > MAX_DATA_ROWS) {
                break;
            }
            // 沒有編號的列不略過，交給驗證回報：完整覆蓋時漏掉一列等於刪除那筆資產
            out.add(new RawRow(sheet, r + 1, values));
        }
        return new TableResult(cols != null, List.of());
    }

    private static String at(List<String> row, Integer index) {
        return index == null || index >= row.size() ? null : row.get(index);
    }

    private static String compact(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }

    private static Map<OfficialColumn, Integer> mapColumns(List<String> header) {
        Map<OfficialColumn, Integer> cols = new EnumMap<>(OfficialColumn.class);
        for (int c = 0; c < header.size(); c++) {
            OfficialColumn col = OfficialColumn.byHeader(compact(header.get(c)));
            if (col != null) {
                cols.putIfAbsent(col, c);
            }
        }
        return cols;
    }

    private static Result finish(List<RawRow> rows, List<String> errors) {
        if (rows.size() > MAX_DATA_ROWS) {
            errors.add("資料超過 " + MAX_DATA_ROWS + " 筆，無法匯入。");
            return new Result(List.of(), errors);
        }
        return new Result(rows, errors);
    }
}
