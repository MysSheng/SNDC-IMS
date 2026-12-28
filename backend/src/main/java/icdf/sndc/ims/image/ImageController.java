package icdf.sndc.ims.image;

import icdf.sndc.ims.image.ImageService.ImageFile;
import icdf.sndc.ims.image.ImageService.ImageResponse;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** 資產照片。登入後（含免登入檢視）都能看；上傳與刪除只開放 ADMIN（見 SecurityConfig）。 */
@RestController
@RequestMapping("/api/v1")
public class ImageController {

    private final ImageService images;

    public ImageController(ImageService images) {
        this.images = images;
    }

    @GetMapping("/assets/{assetId}/images")
    public List<ImageResponse> list(@PathVariable UUID assetId) {
        return images.list(assetId);
    }

    @PostMapping(value = "/assets/{assetId}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImageResponse upload(@PathVariable UUID assetId, @RequestPart("file") MultipartFile file) throws IOException {
        return images.add(assetId, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping("/images/{imageId}")
    public ResponseEntity<Resource> content(@PathVariable UUID imageId) {
        ImageFile file = images.open(imageId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(1)).cachePrivate())
                .body(new FileSystemResource(file.path()));
    }

    @DeleteMapping("/images/{imageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID imageId) {
        images.delete(imageId);
    }
}
