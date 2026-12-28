package icdf.sndc.ims.asset;

import icdf.sndc.ims.support.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 一次更新、報銷（含拆分）、撤回、一次清除，以及照片。 */
class ReviewFlowIntegrationTest extends ApiTestSupport {

    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};

    String token;
    String location;
    String custodian;

    @BeforeEach
    void seed() throws Exception {
        cleanDatabase();
        token = registerAndGetToken("管理者");
        location = read(postJson("/api/v1/locations", Map.of("name", "第一辦公室")), "$.id");
        custodian = read(postJson("/api/v1/managers", Map.of("displayName", "李大豪")), "$.id");
    }

    @Test
    void approveOnlyTouchesListedAssetsWithExpectedStatus() throws Exception {
        String a = create("A001", 1), b = create("A002", 1), c = create("A003", 1);
        jdbc.update("UPDATE assets SET review_status = 'MODIFIED' WHERE asset_code = 'A003'");
        // A002 被排除；A003 不是「新增」，略過
        postJson("/api/v1/assets/review/approve", Map.of("status", "NEW", "ids", List.of(a, c)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.processed").value(1))
                .andExpect(jsonPath("$.skipped").value(1));
        assertThat(statusOf(a)).isEqualTo("IN_USE");
        assertThat(statusOf(b)).isEqualTo("NEW");
        assertThat(statusOf(c)).isEqualTo("MODIFIED");
        perform(get("/api/v1/assets/review/summary"))
                .andExpect(jsonPath("$.counts.NEW").value(1))
                .andExpect(jsonPath("$.counts.IN_USE").value(1))
                .andExpect(jsonPath("$.counts.MODIFIED").value(1))
                .andExpect(jsonPath("$.counts.DISPOSED").value(0));
        postJson("/api/v1/assets/review/approve", Map.of("status", "DISPOSED", "ids", List.of(a)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void partialWriteOffSplitsAndWithdrawMergesBack() throws Exception {
        String a = create("A001", 10);
        setReviewStatus("IN_USE");
        writeOff(a, 3).andExpect(status().isOk());

        perform(get("/api/v1/assets/" + a))
                .andExpect(jsonPath("$.quantity").value(7))
                .andExpect(jsonPath("$.reviewStatus").value("IN_USE"));
        ResultActions disposed = perform(get("/api/v1/assets").param("reviewStatus", "DISPOSED"))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].assetCode").value("A001"))
                .andExpect(jsonPath("$.items[0].split").value(true))
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.items[0].impairmentReason").value("超過使用年限且損壞"));
        String part = read(disposed, "$.items[0].id");
        perform(get("/api/v1/assets").param("assetCode", "A001")).andExpect(jsonPath("$.totalItems").value(2));
        upload(part, JPEG).andExpect(status().isCreated());

        postJson("/api/v1/assets/write-off/withdraw", Map.of("ids", List.of(part)))
                .andExpect(jsonPath("$.processed").value(1));
        perform(get("/api/v1/assets"))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].id").value(a))
                .andExpect(jsonPath("$.items[0].quantity").value(10))
                .andExpect(jsonPath("$.items[0].impairmentReason").doesNotExist());
        // 拆分期間加的照片一併併回
        perform(get("/api/v1/assets/" + a + "/images")).andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void splitsSurviveWhenOriginalIsAlsoWrittenOff() throws Exception {
        String a = create("A001", 10);
        setReviewStatus("MODIFIED");
        writeOff(a, 3).andExpect(status().isOk());
        writeOff(a, 2).andExpect(status().isOk());
        writeOff(a, null).andExpect(status().isOk());
        assertThat(total()).isEqualTo(10);

        String part = jdbc.queryForObject("SELECT id FROM assets WHERE quantity = 3", Object.class).toString();
        String part2 = jdbc.queryForObject("SELECT id FROM assets WHERE quantity = 2", Object.class).toString();
        postJson("/api/v1/assets/write-off/withdraw", Map.of("ids", List.of(part))).andExpect(status().isOk());
        assertThat(total()).isEqualTo(10);
        assertThat(statusOf(part)).isEqualTo("MODIFIED");

        // 原紀錄已清除後再撤回：拆分紀錄接手原編號並合併，數量不會遺失
        postJson("/api/v1/assets/review/purge", Map.of("ids", List.of(a))).andExpect(jsonPath("$.processed").value(1));
        postJson("/api/v1/assets/write-off/withdraw", Map.of("ids", List.of(part2))).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT quantity FROM assets WHERE asset_code = 'A001'", Integer.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assets", Integer.class)).isEqualTo(1);
    }

    @Test
    void writeOffIsAllOrNothingAndRejectsNew() throws Exception {
        String a = create("A001", 2);
        setReviewStatus("IN_USE");
        String fresh = create("A002", 1);
        postJson("/api/v1/assets/export/write-off", Map.of("title", "報銷", "items", List.of(
                Map.of("id", a, "reason", "損壞"), Map.of("id", fresh, "reason", "損壞"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WRITE_OFF_NOT_ALLOWED"));
        assertThat(statusOf(a)).isEqualTo("IN_USE");
        writeOff(a, 3).andExpect(status().isBadRequest());
        postJson("/api/v1/assets/export/write-off", Map.of("title", "報銷", "items", List.of(Map.of("id", a, "reason", " "))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void purgeRemovesOnlyDisposedWithPhotos() throws Exception {
        String a = create("A001", 1), b = create("A002", 1);
        setReviewStatus("IN_USE");
        upload(a, JPEG).andExpect(status().isCreated());
        writeOff(a, null).andExpect(status().isOk());
        postJson("/api/v1/assets/review/purge", Map.of("ids", List.of(a, b)))
                .andExpect(jsonPath("$.processed").value(1))
                .andExpect(jsonPath("$.skipped").value(1));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM assets", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM asset_images", Integer.class)).isZero();
        assertThat(statusOf(b)).isEqualTo("IN_USE");
    }

    @Test
    void photosAreLimitedValidatedAndDoNotChangeStatus() throws Exception {
        String a = create("A001", 1);
        setReviewStatus("IN_USE");
        String image = read(upload(a, JPEG).andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/jpeg")), "$.id");
        assertThat(statusOf(a)).isEqualTo("IN_USE");
        mvc.perform(bearer(get("/api/v1/images/" + image), guestToken()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG))
                .andExpect(content().bytes(JPEG));
        upload(a, "<html>".getBytes()).andExpect(status().isBadRequest());
        for (int i = 1; i < 10; i++) {
            upload(a, JPEG).andExpect(status().isCreated());
        }
        upload(a, JPEG).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IMAGE_LIMIT_REACHED"));
        perform(delete("/api/v1/images/" + image)).andExpect(status().isNoContent());
        perform(get("/api/v1/images/" + image)).andExpect(status().isNotFound());
        perform(get("/api/v1/assets/" + a + "/images")).andExpect(jsonPath("$.length()").value(9));
    }

    // ------------------------------------------------------------------

    private String create(String code, int quantity) throws Exception {
        Map<String, Object> body = assetBody(code, "椅子", custodian, location);
        body.put("quantity", quantity);
        return read(postJson("/api/v1/assets", body).andExpect(status().isCreated()), "$.id");
    }

    private ResultActions writeOff(String id, Integer quantity) throws Exception {
        Map<String, Object> item = quantity == null ? Map.of("id", id, "reason", "超過使用年限且損壞")
                : Map.of("id", id, "quantity", quantity, "reason", "超過使用年限且損壞");
        return postJson("/api/v1/assets/export/write-off", Map.of("title", "報銷清單", "items", List.of(item)));
    }

    private ResultActions upload(String id, byte[] bytes) throws Exception {
        return perform(multipart("/api/v1/assets/" + id + "/images")
                .file(new MockMultipartFile("file", "p.jpg", "image/jpeg", bytes)));
    }

    private String statusOf(String id) {
        return jdbc.queryForObject("SELECT review_status FROM assets WHERE id = ?", String.class, java.util.UUID.fromString(id));
    }

    private int total() {
        return jdbc.queryForObject("SELECT SUM(quantity) FROM assets", Integer.class);
    }

    private ResultActions perform(org.springframework.test.web.servlet.RequestBuilder req) throws Exception {
        if (req instanceof org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> b) {
            b.header("Authorization", "Bearer " + token);
        }
        return mvc.perform(req);
    }

    private ResultActions postJson(String url, Map<?, ?> body) throws Exception {
        MockHttpServletRequestBuilder req = post(url).contentType(MediaType.APPLICATION_JSON).content(toJson(body));
        return perform(req);
    }
}
