package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.ReviewResult;
import icdf.sndc.ims.asset.AssetDtos.ReviewSummary;
import icdf.sndc.ims.asset.AssetDtos.WriteOffItem;
import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.common.TextNormalizer;
import icdf.sndc.ims.image.AssetImage;
import icdf.sndc.ims.image.AssetImageRepository;
import icdf.sndc.ims.image.ImageStorage;
import icdf.sndc.ims.office.AssetOfficeLogRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 審核狀態的流程：
 * <ul>
 *   <li>一次更新：ICDF 審核後，把「新增」或「已修改」改為「使用中」。</li>
 *   <li>報銷：改為「已報銷」；只報銷部分數量時拆成兩筆。</li>
 *   <li>撤回報銷：恢復原狀，拆分的紀錄合併回去。</li>
 *   <li>一次清除：ICDF 審核後，永久刪除「已報銷」的資產與照片。</li>
 * </ul>
 */
@Service
public class AssetReviewService {

    /** 報銷清單一個物品一列，因此限制一次報銷的物品總數。 */
    static final int MAX_WRITE_OFF_ITEMS = 5000;

    private final AssetRepository assets;
    private final AssetImageRepository images;
    private final AssetOfficeLogRepository officeLogs;
    private final ImageStorage storage;

    public AssetReviewService(AssetRepository assets, AssetImageRepository images,
                              AssetOfficeLogRepository officeLogs, ImageStorage storage) {
        this.assets = assets;
        this.images = images;
        this.officeLogs = officeLogs;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public ReviewSummary summary() {
        Map<ReviewStatus, Long> counts = new EnumMap<>(ReviewStatus.class);
        for (ReviewStatus s : ReviewStatus.values()) {
            counts.put(s, 0L);
        }
        for (Object[] row : assets.countByReviewStatus()) {
            counts.put((ReviewStatus) row[0], (Long) row[1]);
        }
        return new ReviewSummary(counts);
    }

    /** 只處理狀態仍與畫面上相同的資產；期間被改過的會略過，不會把沒看過的變更一起核准。 */
    @Transactional
    public ReviewResult approve(ReviewStatus status, Collection<UUID> ids) {
        if (status != ReviewStatus.NEW && status != ReviewStatus.MODIFIED) {
            throw ApiException.invalidField("status", "Status must be NEW or MODIFIED");
        }
        Set<UUID> wanted = new HashSet<>(ids);
        List<Asset> found = withStatus(wanted, status);
        found.forEach(a -> a.resetReviewStatus(ReviewStatus.IN_USE));
        return new ReviewResult(found.size(), wanted.size() - found.size());
    }

    /** 永久刪除；只處理「已報銷」的資產。 */
    @Transactional
    public ReviewResult purge(Collection<UUID> ids) {
        Set<UUID> wanted = new HashSet<>(ids);
        List<Asset> found = withStatus(wanted, ReviewStatus.DISPOSED);
        remove(found);
        return new ReviewResult(found.size(), wanted.size() - found.size());
    }

    /**
     * 將資產改為「已報銷」，依傳入順序回傳要列入報銷清單的紀錄。
     * 只接受「使用中」與「已修改」；已報銷的資產要先撤回才能重新報銷。
     */
    @Transactional
    public List<Asset> writeOff(List<WriteOffItem> items) {
        Map<UUID, Asset> byId = assets.findByIdInAndDeletedAtIsNull(items.stream().map(WriteOffItem::id).toList())
                .stream().collect(Collectors.toMap(Asset::getId, Function.identity()));
        Set<UUID> seen = new HashSet<>();
        long total = 0;
        // 先全部檢查再變更
        for (WriteOffItem item : items) {
            Asset a = byId.get(item.id());
            if (a == null) {
                throw ApiException.notFound("Asset");
            }
            if (!seen.add(item.id())) {
                throw ApiException.invalidField("items", "An asset can only be listed once");
            }
            if (a.getReviewStatus() == ReviewStatus.NEW) {
                throw new ApiException(HttpStatus.CONFLICT, "WRITE_OFF_NOT_ALLOWED",
                        a.getOfficialCode() + " has not been reviewed yet; delete it instead of writing it off");
            }
            if (a.getReviewStatus() == ReviewStatus.DISPOSED) {
                throw new ApiException(HttpStatus.CONFLICT, "WRITE_OFF_NOT_ALLOWED",
                        a.getOfficialCode() + " is already written off; withdraw it first");
            }
            int quantity = item.quantity() == null ? a.getQuantity() : item.quantity();
            if (quantity > a.getQuantity()) {
                throw ApiException.invalidField("quantity",
                        a.getOfficialCode() + " has only " + a.getQuantity() + " item(s)");
            }
            total += quantity;
        }
        if (total > MAX_WRITE_OFF_ITEMS) {
            throw ApiException.invalidField("quantity",
                    "At most " + MAX_WRITE_OFF_ITEMS + " items can be written off at once");
        }
        List<Asset> result = new ArrayList<>();
        for (WriteOffItem item : items) {
            Asset a = byId.get(item.id());
            int quantity = item.quantity() == null ? a.getQuantity() : item.quantity();
            Asset target = a;
            if (quantity < a.getQuantity()) {
                target = assets.save(a.splitOff(quantity, assets.nextInternalCode(a.getOfficialCode(), "R")));
            }
            target.dispose(TextNormalizer.normalize(item.reason()));
            assets.flush();   // 讓下一筆拆分能查到剛使用的內部編號
            result.add(target);
        }
        return result;
    }

    @Transactional
    public ReviewResult withdraw(Collection<UUID> ids) {
        Set<UUID> wanted = new HashSet<>(ids);
        List<Asset> found = withStatus(wanted, ReviewStatus.DISPOSED);
        found.forEach(Asset::withdrawDisposal);
        assets.flush();
        Set<String> codes = found.stream().map(Asset::getOfficialCode)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        codes.forEach(this::mergeSplits);
        return new ReviewResult(found.size(), wanted.size() - found.size());
    }

    /** 把已撤回的拆分紀錄合併回原資產；原資產仍是「已報銷」時先保持分開，等它也撤回時再合併。 */
    private void mergeSplits(String code) {
        Asset main = assets.findByAssetCode(code).orElse(null);
        List<Asset> parts = new ArrayList<>(assets.findBySplitFromCodeAndDeletedAtIsNull(code).stream()
                .filter(a -> a.getReviewStatus() != ReviewStatus.DISPOSED).toList());
        if (parts.isEmpty()) {
            return;
        }
        if (main == null || main.isDeleted()) {
            // 原資產已清除或刪除：由第一筆拆分紀錄接手原本的編號
            if (main != null) {
                main.setAssetCode(assets.nextInternalCode(code, "D"));
                assets.saveAndFlush(main);
            }
            main = parts.remove(0);
            main.changeCode(code);
            assets.saveAndFlush(main);
        } else if (main.getReviewStatus() == ReviewStatus.DISPOSED) {
            return;
        }
        if (parts.isEmpty()) {
            return;
        }
        for (Asset part : parts) {
            main.setQuantity(main.getQuantity() + part.getQuantity());
            for (AssetImage image : images.findByAssetIdOrderByCreatedAtAsc(part.getId())) {
                image.moveTo(main);
            }
        }
        images.flush();
        remove(parts);
    }

    private List<Asset> withStatus(Set<UUID> ids, ReviewStatus status) {
        return assets.findByIdInAndDeletedAtIsNull(ids).stream()
                .filter(a -> a.getReviewStatus() == status).toList();
    }

    /** 連同照片與存放紀錄永久刪除。 */
    private void remove(List<Asset> targets) {
        if (targets.isEmpty()) {
            return;
        }
        List<UUID> ids = targets.stream().map(Asset::getId).toList();
        List<AssetImage> photos = images.findByAssetIdInOrderByCreatedAtAsc(ids);
        images.deleteAll(photos);
        images.flush();
        officeLogs.deleteByAssetIdIn(ids);
        officeLogs.flush();
        assets.deleteAll(targets);
        storage.deleteAfterCommit(photos.stream().map(AssetImage::getObjectKey).toList());
    }
}
