package icdf.sndc.ims.office;

import icdf.sndc.ims.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/**
 * 資產存放辦公室：智慧導航平面圖上的一個房間。siteCode 對應 App 的 NavLocation.id（例如 data-center），
 * floor 為「1F」「2F」，roomCode 為平面圖 SVG 中的房間 id。第一次有資產存放時才建立。
 */
@Entity
@Table(name = "offices")
public class Office extends BaseEntity {

    @Column(name = "site_code", nullable = false, length = 50)
    private String siteCode;

    @Column(nullable = false, length = 10)
    private String floor;

    @Column(name = "room_code", nullable = false, length = 50)
    private String roomCode;

    /** 平面圖上的房間名稱（例如「辦公室 R03」）；可為空。 */
    @Column(name = "display_name", length = 100)
    private String displayName;

    protected Office() {}

    public Office(String siteCode, String floor, String roomCode, String displayName) {
        this.siteCode = siteCode;
        this.floor = floor;
        this.roomCode = roomCode;
        this.displayName = displayName;
    }

    public String getSiteCode() { return siteCode; }
    public String getFloor() { return floor; }
    public String getRoomCode() { return roomCode; }
    public String getDisplayName() { return displayName; }

    void setDisplayName(String displayName) { this.displayName = displayName; }
}
