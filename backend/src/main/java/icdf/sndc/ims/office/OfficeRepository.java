package icdf.sndc.ims.office;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OfficeRepository extends JpaRepository<Office, UUID> {

    Optional<Office> findBySiteCodeAndFloorAndRoomCode(String siteCode, String floor, String roomCode);

    List<Office> findBySiteCodeOrderByFloorAscRoomCodeAsc(String siteCode);

    List<Office> findAllByOrderBySiteCodeAscFloorAscRoomCodeAsc();

    /** 每間辦公室目前存放的資產筆數（不含 Soft Deleted）；回傳 [officeId, count]。 */
    @Query("select a.office.id, count(a) from Asset a where a.deletedAt is null and a.office is not null group by a.office.id")
    List<Object[]> countActiveAssetsByOffice();

    @Query("select count(a) from Asset a where a.deletedAt is null and a.office.id = :officeId")
    long countActiveAssets(@Param("officeId") UUID officeId);
}
