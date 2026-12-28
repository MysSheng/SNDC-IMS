package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.ApproveRequest;
import icdf.sndc.ims.asset.AssetDtos.IdsRequest;
import icdf.sndc.ims.asset.AssetDtos.ReviewResult;
import icdf.sndc.ims.asset.AssetDtos.ReviewSummary;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 審核狀態：統計、一次更新、撤回報銷、一次清除。寫入只開放 ADMIN（見 SecurityConfig）。 */
@RestController
@RequestMapping("/api/v1/assets")
public class AssetReviewController {

    private final AssetReviewService review;

    public AssetReviewController(AssetReviewService review) {
        this.review = review;
    }

    @GetMapping("/review/summary")
    public ReviewSummary summary() {
        return review.summary();
    }

    @PostMapping("/review/approve")
    public ReviewResult approve(@Valid @RequestBody ApproveRequest request) {
        return review.approve(request.status(), request.ids());
    }

    @PostMapping("/review/purge")
    public ReviewResult purge(@Valid @RequestBody IdsRequest request) {
        return review.purge(request.ids());
    }

    @PostMapping("/write-off/withdraw")
    public ReviewResult withdraw(@Valid @RequestBody IdsRequest request) {
        return review.withdraw(request.ids());
    }
}
