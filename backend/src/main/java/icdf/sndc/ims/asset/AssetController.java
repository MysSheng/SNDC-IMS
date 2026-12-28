package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.AssetQuery;
import icdf.sndc.ims.asset.AssetDtos.AssetRequest;
import icdf.sndc.ims.asset.AssetDtos.AssetResponse;
import icdf.sndc.ims.common.ApiException;
import icdf.sndc.ims.common.PageResponse;
import icdf.sndc.ims.security.Access;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/assets")
public class AssetController {

    private final AssetService assetService;

    public AssetController(AssetService assetService) {
        this.assetService = assetService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AssetResponse create(@Valid @RequestBody AssetRequest request) {
        return assetService.create(request);
    }

    @GetMapping
    public PageResponse<AssetResponse> search(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String assetCode,
            @RequestParam(required = false) String itemName,
            @RequestParam(required = false) String techMission,
            @RequestParam(required = false) UUID managerId,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) ExpiryStatus expiryStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate purchasedFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate purchasedTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiresFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiresTo,
            @RequestParam(required = false) Integer minQuantity,
            @RequestParam(required = false) java.util.List<String> itemNames,
            @RequestParam(required = false) UUID officeId,
            @RequestParam(required = false) Boolean noOffice,
            @RequestParam(required = false) ReviewStatus reviewStatus,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        boolean admin = Access.isAdmin(jwt);
        if (!admin && managerId != null) {
            // 否則可以用保管人 ID 篩選，反推出每筆資產的保管人
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Access denied");
        }
        AssetQuery query = new AssetQuery(keyword, assetCode, itemName, techMission, managerId, locationId,
                expiryStatus, purchasedFrom, purchasedTo, expiresFrom, expiresTo, minQuantity, itemNames,
                officeId, Boolean.TRUE.equals(noOffice), reviewStatus);
        PageResponse<AssetResponse> result = assetService.search(query, page, size, sort);
        return admin ? result : result.map(AssetResponse::forViewer);
    }

    @GetMapping("/duplicates")
    public java.util.List<DuplicateItem> duplicates() {
        return assetService.duplicates();
    }

    @GetMapping("/{id}")
    public AssetResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        AssetResponse asset = assetService.get(id);
        return Access.isAdmin(jwt) ? asset : asset.forViewer();
    }

    @PutMapping("/{id}")
    public AssetResponse update(@PathVariable UUID id, @Valid @RequestBody AssetRequest request) {
        return assetService.update(id, request);
    }

    /** 只能刪除「新增」的資產；其他一律走報銷流程。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        assetService.delete(id);
    }
}
