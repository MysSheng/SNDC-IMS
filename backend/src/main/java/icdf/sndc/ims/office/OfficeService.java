package icdf.sndc.ims.office;

import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.common.TextNormalizer;
import icdf.sndc.ims.office.OfficeDtos.OfficeResponse;
import icdf.sndc.ims.office.OfficeDtos.OfficeTarget;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class OfficeService {

    /** 目前有平面圖的地點（對應 App 的 NavLocation.DATA_CENTER.id）。 */
    static final Set<String> ALLOWED_SITES = Set.of("data-center");
    private static final Pattern FLOOR = Pattern.compile("^[0-9]{1,2}F$");
    private static final Pattern ROOM_CODE = Pattern.compile("^[A-Za-z0-9_-]{1,50}$");
    private static final int MAX_NAME = 100;

    private final OfficeRepository officeRepository;

    public OfficeService(OfficeRepository officeRepository) {
        this.officeRepository = officeRepository;
    }

    /**
     * 取得或建立辦公室；roomName 非空白且與目前名稱不同時更新名稱。
     * field 為錯誤訊息中的欄位前綴（例如 "office"）。
     */
    @Transactional
    public Office findOrCreate(OfficeTarget target, String field) {
        String siteCode = validateSite(target.siteCode(), field + ".siteCode");
        String floor = validateFloor(target.floor(), field + ".floor");
        String roomCode = validateRoom(target.roomCode(), field + ".roomCode");
        String name = TextNormalizer.normalize(target.roomName());
        if (name != null && name.length() > MAX_NAME) {
            throw ApiException.invalidField(field + ".roomName", "Room name must be at most 100 characters");
        }
        return officeRepository.findBySiteCodeAndFloorAndRoomCode(siteCode, floor, roomCode)
                .map(o -> {
                    if (name != null && !name.equals(o.getDisplayName())) {
                        o.setDisplayName(name);
                    }
                    return o;
                })
                .orElseGet(() -> officeRepository.save(new Office(siteCode, floor, roomCode, name)));
    }

    @Transactional(readOnly = true)
    public List<OfficeResponse> list(String siteCode) {
        String site = TextNormalizer.normalize(siteCode);
        List<Office> offices = site == null
                ? officeRepository.findAllByOrderBySiteCodeAscFloorAscRoomCodeAsc()
                : officeRepository.findBySiteCodeOrderByFloorAscRoomCodeAsc(site);
        Map<UUID, Long> counts = new HashMap<>();
        for (Object[] row : officeRepository.countActiveAssetsByOffice()) {
            counts.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return offices.stream().map(o -> OfficeResponse.of(o, counts.getOrDefault(o.getId(), 0L))).toList();
    }

    @Transactional(readOnly = true)
    public OfficeResponse lookup(String siteCode, String floor, String roomCode) {
        String site = validateSite(siteCode, "siteCode");
        String f = validateFloor(floor, "floor");
        String room = validateRoom(roomCode, "roomCode");
        Office o = officeRepository.findBySiteCodeAndFloorAndRoomCode(site, f, room)
                .orElseThrow(() -> ApiException.notFound("Office"));
        return OfficeResponse.of(o, officeRepository.countActiveAssets(o.getId()));
    }

    private static String validateSite(String raw, String field) {
        String v = TextNormalizer.normalize(raw);
        if (v == null || !ALLOWED_SITES.contains(v)) {
            throw ApiException.invalidField(field, "Unknown site");
        }
        return v;
    }

    private static String validateFloor(String raw, String field) {
        String v = TextNormalizer.normalize(raw);
        if (v == null || !FLOOR.matcher(v).matches()) {
            throw ApiException.invalidField(field, "Floor must look like 1F");
        }
        return v;
    }

    private static String validateRoom(String raw, String field) {
        String v = TextNormalizer.normalize(raw);
        if (v == null || !ROOM_CODE.matcher(v).matches()) {
            throw ApiException.invalidField(field, "Room code may contain only letters, digits, underscore and hyphen");
        }
        return v;
    }
}
