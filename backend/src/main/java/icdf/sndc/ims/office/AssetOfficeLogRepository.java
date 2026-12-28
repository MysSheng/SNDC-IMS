package icdf.sndc.ims.office;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AssetOfficeLogRepository extends JpaRepository<AssetOfficeLog, UUID> {
    List<AssetOfficeLog> findByAssetIdOrderByChangedAtAsc(UUID assetId);

    void deleteByAssetIdIn(Collection<UUID> assetIds);
}
