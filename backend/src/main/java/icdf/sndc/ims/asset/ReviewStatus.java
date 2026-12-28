package icdf.sndc.ims.asset;

/**
 * 審核狀態：軟體自用，方便追蹤哪些本地變更還沒經過 ICDF 審核；不是 ICDF 檔案中的「狀態」欄，也不會匯出。
 */
public enum ReviewStatus {
    /** 新增：本地新增、ICDF 尚未審核。只有這個狀態可以直接刪除。 */
    NEW("新增"),
    /** 使用中：與 ICDF 一致。 */
    IN_USE("使用中"),
    /** 已修改：改過 ICDF 檔案中的欄位，尚未審核。 */
    MODIFIED("已修改"),
    /** 已報銷：已列入報銷清單；ICDF 審核後才由管理者一次清除。 */
    DISPOSED("已報銷");

    private final String label;

    ReviewStatus(String label) {
        this.label = label;
    }

    public String label() { return label; }
}
