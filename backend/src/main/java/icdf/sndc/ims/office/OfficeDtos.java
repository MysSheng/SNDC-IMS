package icdf.sndc.ims.office;

import java.util.UUID;

public final class OfficeDtos {

    private OfficeDtos() {}

    /** 要存放到的辦公室（平面圖上選取的房間）。roomName 選填，最多 100 字。 */
    public record OfficeTarget(String siteCode, String floor, String roomCode, String roomName) {}

    /** 資產上的辦公室精簡表示；name 為房間名稱（可能為 null）。 */
    public record OfficeRef(UUID id, String siteCode, String floor, String roomCode, String name) {
        public static OfficeRef of(Office o) {
            return o == null ? null
                    : new OfficeRef(o.getId(), o.getSiteCode(), o.getFloor(), o.getRoomCode(), o.getDisplayName());
        }
    }

    /** assetCount：目前存放的資產筆數（不含已刪除）。 */
    public record OfficeResponse(UUID id, String siteCode, String floor, String roomCode, String name,
                                 long assetCount) {
        static OfficeResponse of(Office o, long assetCount) {
            return new OfficeResponse(o.getId(), o.getSiteCode(), o.getFloor(), o.getRoomCode(), o.getDisplayName(),
                    assetCount);
        }
    }
}
