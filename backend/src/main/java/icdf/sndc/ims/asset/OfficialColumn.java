package icdf.sndc.ims.asset;

/** ICDF 資產檔的 29 個欄位；順序與名稱必須與正式檔案完全一致（「處裡方式」為檔案原字）。匯入與匯出共用。 */
enum OfficialColumn {
    MISSION("駐團名稱", 18),
    ACQUISITION("類型", 11),
    CONDITION("狀態", 9),
    CATEGORY("類別", 14),
    CODE("財產編號", 18),
    NAME("財產名稱", 20),
    PROJECT("計畫別", 20),
    UNIT("單位", 7),
    FUNDING("經費來源", 14),
    UNIT_PRICE("單價", 13),
    SPEC("規格", 36),
    CURRENCY("幣別", 7),
    EXCHANGE_RATE("匯率", 10),
    PURCHASE_DATE("購買日期", 12),
    LOCATION("放置地點", 16),
    CUSTODIAN("保管人", 12),
    PLATE("車牌號碼", 12),
    LIFE("使用年限", 10),
    QUANTITY("數量", 7),
    POSTING_DATE("入帳日期", 12),
    EXPENSE_YEAR("支帳年度", 10),
    PROCUREMENT_NO("購案次號", 14),
    SCRAP_DATE("報廢日期", 12),
    IMPAIRMENT_REASON("減損原因", 24),
    HANDOVER_PLACE("繳出地點", 14),
    DISPOSAL_METHOD("處裡方式", 14),
    SUBSTITUTE_SERVICE("外交替代役財產", 16),
    REGIONAL_PROJECT("地域司專案計畫", 16),
    REMARKS("備註", 30);

    private final String header;
    private final int width;

    OfficialColumn(String header, int width) {
        this.header = header;
        this.width = width;
    }

    String header() { return header; }
    int width() { return width; }

    /** 依表頭文字（已去除空白）找欄位；ICDF 日後若把錯字改成「處理方式」也能讀取。 */
    static OfficialColumn byHeader(String text) {
        if (text.equals("處理方式")) {
            return DISPOSAL_METHOD;
        }
        for (OfficialColumn c : values()) {
            if (c.header.equals(text)) {
                return c;
            }
        }
        return null;
    }
}
