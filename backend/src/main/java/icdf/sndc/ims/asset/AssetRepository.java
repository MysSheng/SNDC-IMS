package icdf.sndc.ims.asset;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

import java.util.Optional;
import java.util.UUID;

public interface AssetRepository extends JpaRepository<Asset, UUID>, JpaSpecificationExecutor<Asset> {

    @EntityGraph(attributePaths = {"manager", "location", "office"})
    Optional<Asset> findByIdAndDeletedAtIsNull(UUID id);

    /** 含 Soft Deleted 紀錄：asset_code 全域唯一。 */
    boolean existsByAssetCode(String assetCode);

    Optional<Asset> findByAssetCode(String assetCode);

    /** 產生不重複的內部編號，例如「60109-0003#R1」（R＝拆分報銷、D＝已刪除而讓出編號）。 */
    default String nextInternalCode(String code, String kind) {
        int n = 1;
        while (existsByAssetCode(code + "#" + kind + n)) {
            n++;
        }
        return code + "#" + kind + n;
    }

    @EntityGraph(attributePaths = {"manager", "location", "office"})
    List<Asset> findByDeletedAtIsNull();

    List<Asset> findBySplitFromCodeAndDeletedAtIsNull(String splitFromCode);

    @Query("select a.reviewStatus, count(a) from Asset a where a.deletedAt is null group by a.reviewStatus")
    List<Object[]> countByReviewStatus();

    /** 含 Soft Deleted 紀錄（匯入時同編號的已刪除資產會被恢復）。 */
    List<Asset> findByAssetCodeIn(Collection<String> assetCodes);

    @EntityGraph(attributePaths = {"manager", "location", "office"})
    List<Asset> findByIdInAndDeletedAtIsNull(Collection<UUID> ids);

    @Query("select distinct a.itemName from Asset a where a.deletedAt is null order by a.itemName")
    List<String> findDistinctActiveItemNames(org.springframework.data.domain.Pageable pageable);

    /** 名稱相同即視為同一品項；合計數量大於 1 才列入；排除 Soft Deleted（規格書第 5.2 節）。 */
    @Query("""
            select new icdf.sndc.ims.asset.DuplicateItem(a.itemName, sum(a.quantity), count(a))
            from Asset a
            where a.deletedAt is null
            group by a.itemName
            having sum(a.quantity) > 1
            order by sum(a.quantity) desc, a.itemName asc
            """)
    List<DuplicateItem> findDuplicates();
}
