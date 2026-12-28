package icdf.sndc.ims.office;

import icdf.sndc.ims.support.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 資產存放辦公室：批次存放／移動／清除、紀錄、查詢條件與辦公室查詢。 */
class AssetOfficeApiIntegrationTest extends ApiTestSupport {

    String token;
    String location;
    String custodian;

    @BeforeEach
    void seed() throws Exception {
        cleanDatabase();
        token = registerAndGetToken("存放員");
        location = read(postJson("/api/v1/locations", Map.of("name", "資料中心")).andExpect(status().isCreated()), "$.id");
        custodian = read(postJson("/api/v1/managers", Map.of("displayName", "王小明")).andExpect(status().isCreated()), "$.id");
    }

    @Test
    void assignsBatchAndCreatesOfficeOnce() throws Exception {
        String a = createAsset("O001", "桌子");
        String b = createAsset("O002", "椅子");

        assign(List.of(a, b), office("1F", "R03", "辦公室 R03"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2))
                .andExpect(jsonPath("$.moved").value(0))
                .andExpect(jsonPath("$.unchanged").value(0))
                .andExpect(jsonPath("$.skipped.length()").value(0));

        perform(get("/api/v1/assets/" + a))
                .andExpect(jsonPath("$.office.siteCode").value("data-center"))
                .andExpect(jsonPath("$.reviewStatus").value("NEW"))
                .andExpect(jsonPath("$.office.floor").value("1F"))
                .andExpect(jsonPath("$.office.roomCode").value("R03"))
                .andExpect(jsonPath("$.office.name").value("辦公室 R03"));

        // 再存一次：沒有變更，也不寫紀錄
        assign(List.of(a), office("1F", "R03", null))
                .andExpect(jsonPath("$.updated").value(0))
                .andExpect(jsonPath("$.unchanged").value(1));

        assertThat(count("SELECT COUNT(*) FROM offices")).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM asset_office_logs")).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT changed_by FROM asset_office_logs WHERE asset_id = ?", String.class,
                UUID.fromString(a))).isEqualTo("存放員");
    }

    @Test
    void storingDoesNotChangeReviewStatus() throws Exception {
        String a = createAsset("O005", "桌子");
        setReviewStatus("IN_USE");
        assign(List.of(a), office("1F", "R03", null)).andExpect(status().isOk());
        perform(get("/api/v1/assets/" + a)).andExpect(jsonPath("$.reviewStatus").value("IN_USE"));
    }

    @Test
    void movingWritesLogAndCountsMoved() throws Exception {
        String a = createAsset("O010", "桌子");
        String b = createAsset("O011", "椅子");
        assign(List.of(a), office("1F", "R03", "辦公室 R03")).andExpect(status().isOk());

        assign(List.of(a, b), office("2F", "R21", "辦公室 R21"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(2))
                .andExpect(jsonPath("$.moved").value(1));

        String r03 = officeId("1F", "R03");
        String r21 = officeId("2F", "R21");
        Map<String, Object> log = jdbc.queryForMap(
                "SELECT from_office_id, to_office_id FROM asset_office_logs WHERE asset_id = ? ORDER BY changed_at DESC LIMIT 1",
                UUID.fromString(a));
        assertThat(String.valueOf(log.get("FROM_OFFICE_ID"))).isEqualTo(r03);
        assertThat(String.valueOf(log.get("TO_OFFICE_ID"))).isEqualTo(r21);
        assertThat(count("SELECT COUNT(*) FROM asset_office_logs WHERE asset_id = '" + a + "'")).isEqualTo(2);
    }

    @Test
    void clearsOffice() throws Exception {
        String a = createAsset("O020", "桌子");
        String b = createAsset("O021", "椅子");
        assign(List.of(a), office("1F", "R03", null)).andExpect(status().isOk());

        assign(List.of(a, b), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(1))
                .andExpect(jsonPath("$.moved").value(0))
                .andExpect(jsonPath("$.unchanged").value(1));

        perform(get("/api/v1/assets/" + a)).andExpect(jsonPath("$.office").doesNotExist());
        assertThat(count("SELECT COUNT(*) FROM asset_office_logs WHERE to_office_id IS NULL")).isEqualTo(1);
    }

    @Test
    void skipsDeletedAndUnknownIds() throws Exception {
        String a = createAsset("O030", "桌子");
        String gone = createAsset("O031", "椅子");
        perform(delete("/api/v1/assets/" + gone)).andExpect(status().isNoContent());
        String unknown = UUID.randomUUID().toString();

        assign(List.of(a, gone, unknown), office("1F", "R03", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updated").value(1))
                .andExpect(jsonPath("$.skipped.length()").value(2))
                .andExpect(jsonPath("$.skipped[0]").value(gone))
                .andExpect(jsonPath("$.skipped[1]").value(unknown));
    }

    @Test
    void rejectsInvalidOffice() throws Exception {
        String a = createAsset("O040", "桌子");
        Map<String, Object> bad = office("1F", "R03", null);
        bad.put("siteCode", "head-office");
        assign(List.of(a), bad)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field").value("office.siteCode"));

        assign(List.of(a), office("first", "R03", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field").value("office.floor"));

        assign(List.of(a), office("1F", "R 03", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0].field").value("office.roomCode"));

        assign(List.of(), office("1F", "R03", null)).andExpect(status().isBadRequest());
        assertThat(count("SELECT COUNT(*) FROM offices")).isZero();
    }

    @Test
    void filtersByOfficeAndNoOffice() throws Exception {
        String a = createAsset("O050", "桌子");
        String b = createAsset("O051", "椅子");
        createAsset("O052", "櫃子");
        assign(List.of(a, b), office("1F", "R03", null)).andExpect(status().isOk());
        String r03 = officeId("1F", "R03");

        perform(get("/api/v1/assets").param("officeId", r03))
                .andExpect(jsonPath("$.totalItems").value(2));
        perform(get("/api/v1/assets").param("noOffice", "true"))
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.items[0].assetCode").value("O052"));
        perform(get("/api/v1/assets").param("officeId", r03).param("noOffice", "true"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void lookupAndListIncludeAssetCount() throws Exception {
        perform(get("/api/v1/offices/lookup").param("siteCode", "data-center").param("floor", "1F").param("roomCode", "R03"))
                .andExpect(status().isNotFound());

        String a = createAsset("O060", "桌子");
        String b = createAsset("O061", "椅子");
        assign(List.of(a, b), office("1F", "R03", "辦公室 R03")).andExpect(status().isOk());
        perform(delete("/api/v1/assets/" + b)).andExpect(status().isNoContent());

        perform(get("/api/v1/offices/lookup").param("siteCode", "data-center").param("floor", "1F").param("roomCode", "R03"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("辦公室 R03"))
                .andExpect(jsonPath("$.assetCount").value(1));

        perform(get("/api/v1/offices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].roomCode").value("R03"))
                .andExpect(jsonPath("$[0].assetCount").value(1));
        perform(get("/api/v1/offices").param("siteCode", "other")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void formUpdateKeepsOffice() throws Exception {
        String a = createAsset("O070", "桌子");
        assign(List.of(a), office("1F", "R03", null)).andExpect(status().isOk());

        Map<String, Object> body = assetBody("O070", "大桌子");
        perform(put("/api/v1/assets/" + a).contentType(MediaType.APPLICATION_JSON).content(toJson(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemName").value("大桌子"))
                .andExpect(jsonPath("$.office.roomCode").value("R03"));
    }

    // ------------------------------------------------------------------

    private String createAsset(String code, String name) throws Exception {
        return read(postJson("/api/v1/assets", assetBody(code, name)).andExpect(status().isCreated()), "$.id");
    }

    private Map<String, Object> assetBody(String code, String name) {
        return assetBody(code, name, custodian, location);
    }

    private static Map<String, Object> office(String floor, String roomCode, String roomName) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("siteCode", "data-center");
        m.put("floor", floor);
        m.put("roomCode", roomCode);
        m.put("roomName", roomName);
        return m;
    }

    private ResultActions assign(List<String> ids, Map<String, Object> office) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("assetIds", ids);
        body.put("office", office);
        return perform(put("/api/v1/assets/office").contentType(MediaType.APPLICATION_JSON).content(toJson(body)));
    }

    private String officeId(String floor, String roomCode) {
        return jdbc.queryForObject("SELECT id FROM offices WHERE floor = ? AND room_code = ?", Object.class,
                floor, roomCode).toString();
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private ResultActions perform(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(bearer(req, token));
    }

    private ResultActions postJson(String url, Map<?, ?> body) throws Exception {
        return perform(post(url).contentType(MediaType.APPLICATION_JSON).content(toJson(body)));
    }
}
