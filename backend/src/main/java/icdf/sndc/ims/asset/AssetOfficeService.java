package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.AssignOfficeRequest;
import icdf.sndc.ims.asset.AssetDtos.AssignOfficeResult;
import icdf.sndc.ims.office.AssetOfficeLog;
import icdf.sndc.ims.office.AssetOfficeLogRepository;
import icdf.sndc.ims.office.Office;
import icdf.sndc.ims.office.OfficeService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 批次設定資產的存放辦公室（智慧辦公室管理）；每筆實際變更都寫入 asset_office_logs。 */
@Service
public class AssetOfficeService {

    private final AssetRepository assetRepository;
    private final OfficeService officeService;
    private final AssetOfficeLogRepository logRepository;

    public AssetOfficeService(AssetRepository assetRepository, OfficeService officeService,
                              AssetOfficeLogRepository logRepository) {
        this.assetRepository = assetRepository;
        this.officeService = officeService;
        this.logRepository = logRepository;
    }

    @Transactional
    public AssignOfficeResult assign(AssignOfficeRequest req, String changedBy) {
        Set<UUID> ids = new LinkedHashSet<>(req.assetIds());
        Office target = req.office() == null ? null : officeService.findOrCreate(req.office(), "office");
        UUID targetId = target == null ? null : target.getId();

        Map<UUID, Asset> found = assetRepository.findByIdInAndDeletedAtIsNull(ids).stream()
                .collect(Collectors.toMap(Asset::getId, Function.identity()));
        List<UUID> skipped = new ArrayList<>();
        List<AssetOfficeLog> logs = new ArrayList<>();
        int updated = 0, moved = 0, unchanged = 0;
        Instant now = Instant.now();
        for (UUID id : ids) {
            Asset asset = found.get(id);
            if (asset == null) {
                skipped.add(id);
                continue;
            }
            UUID fromId = asset.getOffice() == null ? null : asset.getOffice().getId();
            if (Objects.equals(fromId, targetId)) {
                unchanged++;
                continue;
            }
            if (fromId != null && targetId != null) {
                moved++;
            }
            asset.setOffice(target);
            logs.add(new AssetOfficeLog(asset.getId(), fromId, targetId, changedBy, now));
            updated++;
        }
        logRepository.saveAll(logs);
        return new AssignOfficeResult(updated, moved, unchanged, skipped);
    }
}
