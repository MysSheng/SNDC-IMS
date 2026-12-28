package icdf.sndc.ims.asset;

import icdf.sndc.ims.support.ApiTestSupport;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** ICDF 資產檔（29 欄）的完整覆蓋匯入、匯出、照片 ZIP 與報銷清單。測試資料皆為虛構。 */
class AssetImportExportIntegrationTest extends ApiTestSupport {

    /** 與專案負責人提供的範例檔表頭完全相同（順序與文字）。 */
    static final List<String> HEADERS = List.of("駐團名稱", "類型", "狀態", "類別", "財產編號", "財產名稱", "計畫別", "單位",
            "經費來源", "單價", "規格", "幣別", "匯率", "購買日期", "放置地點", "保管人", "車牌號碼", "使用年限", "數量",
            "入帳日期", "支帳年度", "購案次號", "報廢日期", "減損原因", "繳出地點", "處裡方式", "外交替代役財產",
            "地域司專案計畫", "備註");

    String token;
    String location;
    String custodian;

    @BeforeEach
    void seed() throws Exception {
        cleanDatabase();
        token = registerAndGetToken("匯入員");
        location = read(postJson("/api/v1/locations", Map.of("name", "第一辦公室")), "$.id");
        custodian = read(postJson("/api/v1/managers", Map.of("displayName", "李大豪")), "$.id");
    }

    @Test
    void importOverwritesEverythingButKeepsPhotosAndOffice() throws Exception {
        String keep = create("K001", "舊名稱");
        create("K002", "檔案中沒有的");
        jdbc.update("UPDATE assets SET review_status = 'IN_USE'");
        perform(multipart("/api/v1/assets/" + keep + "/images")
                .file(new MockMultipartFile("file", "p.jpg", "image/jpeg", ReviewFlowIntegrationTest.JPEG)))
                .andExpect(status().isCreated());
        perform(put("/api/v1/assets/office").contentType(MediaType.APPLICATION_JSON).content(toJson(Map.of(
                "assetIds", List.of(keep),
                "office", Map.of("siteCode", "data-center", "floor", "1F", "roomCode", "R03")))))
                .andExpect(status().isOk());

        byte[] file = xlsx(List.of(
                row("財產編號", "K001", "財產名稱", "新名稱", "購買日期", "2025-03-04", "單價", "1,234.50", "匯率", "31.2",
                        "放置地點", "倉庫", "保管人", "王小明", "數量", "4", "外交替代役財產", "否", "地域司專案計畫", "是"),
                row("財產編號", "N001", "財產名稱", "只有必要欄位")));
        ResultActions preview = preview("icdf.xlsx", file)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.errorCount").value(0))
                .andExpect(jsonPath("$.totalRows").value(2))
                .andExpect(jsonPath("$.createCount").value(1))
                .andExpect(jsonPath("$.updateCount").value(1))
                .andExpect(jsonPath("$.removeCount").value(1))
                .andExpect(jsonPath("$.pendingCount").value(0))
                .andExpect(jsonPath("$.newLocations[0]").value("倉庫"))
                .andExpect(jsonPath("$.newCustodians[0]").value("王小明"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assets WHERE deleted_at IS NULL", Integer.class)).isEqualTo(2);

        confirm(read(preview, "$.token"), false)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(1))
                .andExpect(jsonPath("$.updated").value(1))
                .andExpect(jsonPath("$.removed").value(1));

        perform(get("/api/v1/assets/" + keep))
                .andExpect(jsonPath("$.itemName").value("新名稱"))
                .andExpect(jsonPath("$.unitPrice").value(1234.5))
                .andExpect(jsonPath("$.purchaseDate").value("2025-03-04"))
                .andExpect(jsonPath("$.location.name").value("倉庫"))
                .andExpect(jsonPath("$.manager.name").value("王小明"))
                .andExpect(jsonPath("$.quantity").value(4))
                .andExpect(jsonPath("$.regionalProject").value(true))
                .andExpect(jsonPath("$.category").doesNotExist())   // 檔案空白：清空
                .andExpect(jsonPath("$.reviewStatus").value("IN_USE"))
                .andExpect(jsonPath("$.office.roomCode").value("R03"));
        perform(get("/api/v1/assets/" + keep + "/images")).andExpect(jsonPath("$.length()").value(1));
        perform(get("/api/v1/assets")).andExpect(jsonPath("$.totalItems").value(2));
        // 同一份預覽只能確認一次
        confirm(read(preview, "$.token"), true).andExpect(status().isNotFound());
    }

    @Test
    void pendingLocalChangesNeedExplicitConsent() throws Exception {
        create("P001", "本地新增");
        ResultActions preview = preview("icdf.xlsx", xlsx(List.of(row("財產編號", "N001", "財產名稱", "椅子"))))
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.pendingChanges[0].assetCode").value("P001"))
                .andExpect(jsonPath("$.pendingChanges[0].reviewStatus").value("NEW"));
        String t = read(preview, "$.token");
        confirm(t, false).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PENDING_LOCAL_CHANGES"));
        perform(get("/api/v1/assets").param("assetCode", "P001")).andExpect(jsonPath("$.totalItems").value(1));
        // 被拒絕後同一份預覽仍可用
        confirm(t, true).andExpect(status().isOk()).andExpect(jsonPath("$.removed").value(1));
        // 移除的資產再次出現在檔案中：恢復
        ResultActions again = preview("icdf.xlsx", xlsx(List.of(row("財產編號", "P001", "財產名稱", "回來了"))));
        confirm(read(again, "$.token"), false).andExpect(status().isOk()).andExpect(jsonPath("$.created").value(1));
        perform(get("/api/v1/assets")).andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].itemName").value("回來了"));
    }

    @Test
    void anyErrorBlocksTheWholeFile() throws Exception {
        create("K001", "既有");
        ResultActions r = preview("bad.xlsx", xlsx(List.of(
                row("財產編號", "A1", "財產名稱", "椅子"),
                row("財產編號", "A1", "財產名稱", "重複"),
                row("財產名稱", "沒有編號"),
                row("財產編號", "A2", "財產名稱", "日期錯", "購買日期", "2025-02-30"),
                row("財產編號", "A3", "財產名稱", "數量錯", "數量", "1.5"),
                row("財產編號", "A4", "財產名稱", "是否錯", "外交替代役財產", "也許"),
                row("財產編號", "A5", "財產名稱", "單價錯", "單價", "很貴"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").doesNotExist())
                .andExpect(jsonPath("$.errorCount").value(6))
                .andExpect(jsonPath("$.errors[0].row").value(3));
        assertThat(read(r, "$.errors[1].message")).contains("財產編號");
    }

    @Test
    void incompleteOrEmptyFilesAreRejected() throws Exception {
        List<String> missing = new ArrayList<>(HEADERS);
        missing.remove("保管人");
        String msg = read(preview("m.xlsx", xlsx(missing, List.of(row("財產編號", "A1", "財產名稱", "椅子"))))
                .andExpect(jsonPath("$.token").doesNotExist()), "$.errors[0].message");
        assertThat(msg).contains("保管人");
        // 範例檔只有表頭：不可匯入，否則會清空全部資產
        preview("empty.xlsx", xlsx(List.of()))
                .andExpect(jsonPath("$.token").doesNotExist()).andExpect(jsonPath("$.errorCount").value(1));
        preview("broken.xlsx", new byte[]{'P', 'K', 3, 4, 0, 0}).andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void readsCsvInUtf8AndBig5AndSeveralDateFormats() throws Exception {
        String header = String.join(",", HEADERS).replace("處裡方式", "處理方式");
        for (Charset cs : List.of(StandardCharsets.UTF_8, Charset.forName("MS950"))) {
            StringBuilder csv = new StringBuilder(header).append("\r\n");
            int n = 0;
            for (String d : List.of("2025/3/4", "114/3/4", "20250304", "2025年3月4日")) {
                csv.append(",,,,C").append(++n).append(",\"椅子,大\",,,,,,,,")
                        .append(d).append(",,,,,,,,,,,,,,,\r\n");
            }
            ResultActions p = preview("a.csv", csv.toString().getBytes(cs)).andExpect(jsonPath("$.errorCount").value(0));
            confirm(read(p, "$.token"), false).andExpect(status().isOk());
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assets WHERE purchase_date = DATE '2025-03-04' "
                    + "AND item_name = '椅子,大' AND deleted_at IS NULL", Integer.class)).isEqualTo(4);
        }
    }

    @Test
    void importAcceptsAtMost5000Rows() throws Exception {
        StringBuilder csv = new StringBuilder(String.join(",", HEADERS)).append("\r\n");
        for (int i = 1; i <= 5000; i++) {
            csv.append(",,,,L").append(i).append(",椅子").append(",".repeat(23)).append("\r\n");
        }
        preview("max.csv", csv.toString().getBytes(StandardCharsets.UTF_8))
                .andExpect(jsonPath("$.errorCount").value(0)).andExpect(jsonPath("$.totalRows").value(5000));
        csv.append(",,,,L5001,椅子").append(",".repeat(23)).append("\r\n");
        String msg = read(preview("over.csv", csv.toString().getBytes(StandardCharsets.UTF_8))
                .andExpect(jsonPath("$.token").doesNotExist()), "$.errors[0].message");
        assertThat(msg).contains("5000");
    }

    @Test
    void exportHasExactly29ColumnsAndCanBeImportedBack() throws Exception {
        create("E001", "=危險公式");
        create("E002", "印表機");
        MockHttpServletResponse res = export(Map.of("format", "XLSX"));
        assertThat(fileName(res)).startsWith("資產清單_").endsWith(".xlsx");
        byte[] bytes = res.getContentAsByteArray();
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(texts(sheet.getRow(0))).isEqualTo(HEADERS);
            assertThat(sheet.getLastRowNum()).isEqualTo(2);
            assertThat(sheet.getRow(1).getCell(5).getStringCellValue()).isEqualTo("=危險公式");
            assertThat(sheet.getRow(1).getCell(13).getLocalDateTimeCellValue().toLocalDate()).hasToString("2024-01-15");
            assertThat(sheet.getRow(1).getCell(13).getCellStyle().getDataFormatString()).isEqualTo("yyyy-mm-dd");
            assertThat(sheet.getRow(1).getCell(27).getStringCellValue()).isEqualTo("是");
        }
        String csv = export(Map.of("format", "CSV")).getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF" + String.join(",", HEADERS) + "\r\n").contains("2024-01-15");

        for (byte[] file : List.of(bytes, csv.getBytes(StandardCharsets.UTF_8))) {
            ResultActions p = preview("back", file)
                    .andExpect(jsonPath("$.errorCount").value(0)).andExpect(jsonPath("$.updateCount").value(2));
            confirm(read(p, "$.token"), true).andExpect(status().isOk());
        }
        perform(get("/api/v1/assets").param("assetCode", "E002"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(650.5))
                .andExpect(jsonPath("$.items[0].exchangeRate").value(31.25))
                .andExpect(jsonPath("$.items[0].usefulLifeYears").value(5.0))
                .andExpect(jsonPath("$.items[0].regionalProject").value(true));
    }

    @Test
    void exportCanBeLimitedByStatusOrSelection() throws Exception {
        String a = create("E001", "椅子");
        create("E002", "桌子");
        jdbc.update("UPDATE assets SET review_status = 'IN_USE' WHERE asset_code = 'E002'");
        assertThat(export(Map.of("format", "CSV", "reviewStatuses", List.of("NEW"))).getContentAsString(StandardCharsets.UTF_8))
                .contains("E001").doesNotContain("E002");
        assertThat(export(Map.of("format", "CSV", "ids", List.of(a))).getContentAsString(StandardCharsets.UTF_8))
                .contains("E001").doesNotContain("E002");
        postJson("/api/v1/assets/export", Map.of("reviewStatuses", List.of("DISPOSED"))).andExpect(status().isNotFound());
    }

    @Test
    void photoZipUsesAssetCodesAsNames() throws Exception {
        String a = create("60109/0003", "椅子");
        for (int i = 0; i < 2; i++) {
            perform(multipart("/api/v1/assets/" + a + "/images")
                    .file(new MockMultipartFile("file", "x.jpg", "image/jpeg", ReviewFlowIntegrationTest.JPEG)))
                    .andExpect(status().isCreated());
        }
        MockHttpServletResponse res = postJson("/api/v1/assets/export/photos", Map.of())
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(fileName(res)).endsWith("_含照片.zip");
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(res.getContentAsByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                names.add(e.getName());
            }
        }
        assertThat(names).hasSize(3);
        assertThat(names.get(0)).endsWith(".xlsx");
        assertThat(names.subList(1, 3)).containsExactly("60109_0003_1.jpg", "60109_0003_2.jpg");
    }

    @Test
    void writeOffSheetHasFiveColumnsAndCustomTitle() throws Exception {
        String a = create("W001", "椅子");
        String b = create("W002", "桌子");
        jdbc.update("UPDATE assets SET review_status = 'IN_USE'");
        jdbc.update("UPDATE assets SET quantity = 10 WHERE asset_code = 'W001'");
        MockHttpServletResponse res = postJson("/api/v1/assets/export/write-off", Map.of(
                "title", "ICT計畫 2026/Q4 報銷清單",
                "items", List.of(Map.of("id", b, "reason", "損壞"),
                        Map.of("id", a, "quantity", 3, "reason", "超過使用年限且損壞"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertThat(fileName(res)).isEqualTo("ICT計畫 2026_Q4 報銷清單.xlsx");
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(res.getContentAsByteArray()))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("ICT計畫 2026/Q4 報銷清單");
            assertThat(texts(s.getRow(1))).containsExactly("編號", "物品名稱", "規格", "地點", "報廢原因");
            assertThat(texts(s.getRow(2))).containsExactly("W002", "桌子", "標準規格", "第一辦公室", "損壞");
            // 10 張只報銷 3 張：列 3 列，不顯示數量
            for (int r = 3; r <= 5; r++) {
                assertThat(texts(s.getRow(r))).containsExactly("W001", "椅子", "標準規格", "第一辦公室", "超過使用年限且損壞");
            }
            assertThat(s.getLastRowNum()).isEqualTo(5);
        }
        // 已報銷的資產要先撤回才能重新報銷（規格書第 4.6 節）
        Map<String, Object> again = Map.of("title", "再一次", "items", List.of(Map.of("id", b, "reason", "遺失")));
        postJson("/api/v1/assets/export/write-off", again).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WRITE_OFF_NOT_ALLOWED"));
        postJson("/api/v1/assets/write-off/withdraw", Map.of("ids", List.of(b))).andExpect(status().isOk());
        postJson("/api/v1/assets/export/write-off", again).andExpect(status().isOk());
    }

    @Test
    void writeOffIsLimitedTo5000Items() throws Exception {
        String a = create("W001", "螺絲");
        String b = create("W002", "椅子");
        jdbc.update("UPDATE assets SET review_status = 'IN_USE'");
        jdbc.update("UPDATE assets SET quantity = 5000 WHERE asset_code = 'W001'");
        postJson("/api/v1/assets/export/write-off", Map.of("title", "太多", "items", List.of(
                Map.of("id", a, "reason", "損壞"), Map.of("id", b, "reason", "損壞"))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.details[0].field").value("quantity"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assets WHERE review_status = 'IN_USE'", Integer.class)).isEqualTo(2);
        postJson("/api/v1/assets/export/write-off", Map.of("title", "剛好", "items", List.of(Map.of("id", a, "reason", "損壞"))))
                .andExpect(status().isOk());
    }

    @Test
    void anotherUserCannotConfirmMyImport() throws Exception {
        String t = read(preview("a.xlsx", xlsx(List.of(row("財產編號", "N001", "財產名稱", "椅子")))), "$.token");
        token = registerAndGetToken("別人");
        confirm(t, true).andExpect(status().isNotFound());
        confirm(UUID.randomUUID().toString(), true).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------

    private static Map<String, String> row(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static byte[] xlsx(List<Map<String, String>> rows) throws Exception {
        return xlsx(HEADERS, rows);
    }

    /** 與範例檔相同：工作表1 有表頭，工作表2 為空白。 */
    private static byte[] xlsx(List<String> headers, List<Map<String, String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet s = wb.createSheet("工作表1");
            wb.createSheet("工作表2");
            Row h = s.createRow(0);
            for (int c = 0; c < headers.size(); c++) {
                h.createCell(c).setCellValue(headers.get(c));
            }
            int r = 1;
            for (Map<String, String> m : rows) {
                Row row = s.createRow(r++);
                m.forEach((k, v) -> row.createCell(headers.indexOf(k)).setCellValue(v));
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static List<String> texts(Row row) {
        List<String> out = new ArrayList<>();
        row.forEach(c -> out.add(c.getStringCellValue()));
        return out;
    }

    private static String fileName(MockHttpServletResponse res) {
        String h = res.getHeader("Content-Disposition");
        return URLDecoder.decode(h.substring(h.indexOf("filename*=UTF-8''") + 17).replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private String create(String code, String name) throws Exception {
        return read(postJson("/api/v1/assets", assetBody(code, name, custodian, location)).andExpect(status().isCreated()), "$.id");
    }

    private ResultActions preview(String name, byte[] bytes) throws Exception {
        return perform(multipart("/api/v1/assets/import/preview").file(new MockMultipartFile("file", name, null, bytes)));
    }

    private ResultActions confirm(String t, boolean overwrite) throws Exception {
        return perform(post("/api/v1/assets/import/" + t + "/confirm").param("overwritePending", String.valueOf(overwrite)));
    }

    private MockHttpServletResponse export(Map<String, Object> body) throws Exception {
        return postJson("/api/v1/assets/export", body).andExpect(status().isOk()).andReturn().getResponse();
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> req) throws Exception {
        req.header("Authorization", "Bearer " + token);
        return mvc.perform(req);
    }

    private ResultActions postJson(String url, Map<?, ?> body) throws Exception {
        return perform(post(url).contentType(MediaType.APPLICATION_JSON).content(toJson(body)));
    }
}
