package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.AssetQuery;
import icdf.sndc.ims.period.InventoryPeriod;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** 以 JPA Criteria 組合查詢條件；所有值皆為參數，不拼接 SQL。一律排除 Soft Deleted 紀錄。 */
final class AssetSpecifications {

    private AssetSpecifications() {}

    /** query 內的字串須已正規化。 */
    static Specification<Asset> matching(AssetQuery q, LocalDate today, int soonDays) {
        return (root, query, cb) -> {
            // 清單查詢時一併載入保管人與位置，避免 N+1；分頁的 count 查詢不 fetch
            if (query != null && query.getResultType() != Long.class && query.getResultType() != long.class) {
                root.fetch("manager", JoinType.LEFT);
                root.fetch("location", JoinType.LEFT);
                root.fetch("office", JoinType.LEFT);
            }
            List<Predicate> p = new ArrayList<>();
            p.add(cb.isNull(root.get("deletedAt")));
            if (q.keyword() != null) {
                String like = "%" + escapeLike(q.keyword()) + "%";
                p.add(cb.or(cb.like(root.get("itemName"), like, '\\'), cb.like(root.get("assetCode"), like, '\\'),
                        cb.like(root.get("specification"), like, '\\')));
            }
            if (q.assetCode() != null) {
                p.add(cb.equal(root.get("assetCode"), q.assetCode()));
            }
            if (q.itemNames() != null && !q.itemNames().isEmpty()) {
                p.add(root.get("itemName").in(q.itemNames()));
            }
            if (q.itemName() != null) {
                p.add(cb.like(root.get("itemName"), "%" + escapeLike(q.itemName()) + "%", '\\'));
            }
            if (q.techMission() != null) {
                p.add(cb.equal(root.get("techMission"), q.techMission()));
            }
            if (q.color() != null) {
                p.add(cb.equal(root.get("color"), q.color()));
            }
            if (q.managerId() != null) {
                p.add(cb.equal(root.get("manager").get("id"), q.managerId()));
            }
            if (q.locationId() != null) {
                p.add(cb.equal(root.get("location").get("id"), q.locationId()));
            }
            if (q.officeId() != null) {
                p.add(cb.equal(root.get("office").get("id"), q.officeId()));
            }
            if (q.noOffice()) {
                p.add(cb.isNull(root.get("office")));
            }
            if (q.expiryStatus() != null) {
                Path<LocalDate> expiry = root.get("expectedExpiryDate");
                switch (q.expiryStatus()) {
                    case EXPIRED -> p.add(cb.lessThanOrEqualTo(expiry, today));
                    case EXPIRING_SOON -> p.add(cb.and(cb.greaterThan(expiry, today),
                            cb.lessThanOrEqualTo(expiry, today.plusDays(soonDays))));
                    case VALID -> p.add(cb.greaterThan(expiry, today.plusDays(soonDays)));
                }
            }
            if (q.purchasedFrom() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("purchaseDate"), q.purchasedFrom()));
            }
            if (q.purchasedTo() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("purchaseDate"), q.purchasedTo()));
            }
            if (q.expiresFrom() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("expectedExpiryDate"), q.expiresFrom()));
            }
            if (q.expiresTo() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("expectedExpiryDate"), q.expiresTo()));
            }
            if (q.minQuantity() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("quantity"), q.minQuantity()));
            }
            if (q.year() != null && query != null) {
                // 以 EXISTS 子查詢篩選期別，避免一筆資產屬於多季時在清單中重複出現
                Subquery<UUID> sq = query.subquery(UUID.class);
                Root<Asset> sub = sq.from(Asset.class);
                Join<Asset, InventoryPeriod> period = sub.join("periods");
                List<Predicate> sp = new ArrayList<>();
                sp.add(cb.equal(sub.get("id"), root.get("id")));
                sp.add(cb.equal(period.get("year"), q.year()));
                if (q.quarter() != null) {
                    sp.add(cb.equal(period.get("quarter"), q.quarter()));
                }
                sq.select(sub.get("id")).where(sp.toArray(new Predicate[0]));
                p.add(cb.exists(sq));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
