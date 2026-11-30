package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.AssignOfficeRequest;
import icdf.sndc.ims.asset.AssetDtos.AssignOfficeResult;
import icdf.sndc.ims.security.JwtService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 批次設定資產存放辦公室：PUT /assets/office（office 為 null 代表清除）。 */
@RestController
@RequestMapping("/api/v1/assets")
public class AssetOfficeController {

    private final AssetOfficeService assetOfficeService;

    public AssetOfficeController(AssetOfficeService assetOfficeService) {
        this.assetOfficeService = assetOfficeService;
    }

    @PutMapping("/office")
    public AssignOfficeResult assign(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AssignOfficeRequest request) {
        String username = jwt == null ? null : jwt.getClaimAsString(JwtService.CLAIM_USERNAME);
        return assetOfficeService.assign(request, username);
    }
}
