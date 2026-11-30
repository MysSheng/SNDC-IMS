package icdf.sndc.ims.office;

import icdf.sndc.ims.office.OfficeDtos.OfficeResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/offices")
public class OfficeController {

    private final OfficeService officeService;

    public OfficeController(OfficeService officeService) {
        this.officeService = officeService;
    }

    /** 已建立的辦公室（依地點、樓層、房間代碼排序），含目前存放的資產筆數。 */
    @GetMapping
    public List<OfficeResponse> list(@RequestParam(required = false) String siteCode) {
        return officeService.list(siteCode);
    }

    /** 以平面圖上的房間查辦公室；尚未有任何資產存放過（沒有資料列）時回傳 404。 */
    @GetMapping("/lookup")
    public OfficeResponse lookup(@RequestParam String siteCode, @RequestParam String floor,
                                 @RequestParam String roomCode) {
        return officeService.lookup(siteCode, floor, roomCode);
    }
}
