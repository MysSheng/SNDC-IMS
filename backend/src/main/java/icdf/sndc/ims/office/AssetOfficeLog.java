package icdf.sndc.ims.office;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** 資產存放辦公室的異動紀錄：from 為 null 代表首次存放，to 為 null 代表清除。 */
@Entity
@Table(name = "asset_office_logs")
public class AssetOfficeLog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "asset_id", nullable = false)
    private UUID assetId;

    @Column(name = "from_office_id")
    private UUID fromOfficeId;

    @Column(name = "to_office_id")
    private UUID toOfficeId;

    /** 操作者帳號（JWT 的 username）。 */
    @Column(name = "changed_by", length = 50)
    private String changedBy;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    protected AssetOfficeLog() {}

    public AssetOfficeLog(UUID assetId, UUID fromOfficeId, UUID toOfficeId, String changedBy, Instant changedAt) {
        this.assetId = assetId;
        this.fromOfficeId = fromOfficeId;
        this.toOfficeId = toOfficeId;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    public UUID getId() { return id; }
    public UUID getAssetId() { return assetId; }
    public UUID getFromOfficeId() { return fromOfficeId; }
    public UUID getToOfficeId() { return toOfficeId; }
    public String getChangedBy() { return changedBy; }
    public Instant getChangedAt() { return changedAt; }
}
