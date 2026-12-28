package icdf.sndc.ims.image;

import icdf.sndc.ims.asset.Asset;
import icdf.sndc.ims.asset.AssetRepository;
import icdf.sndc.ims.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 資產照片：每筆最多 10 張。照片是軟體自用資料，增減照片不會改變審核狀態。 */
@Service
public class ImageService {

    public static final int MAX_IMAGES = 10;
    static final long MAX_BYTES = 10L * 1024 * 1024;

    public record ImageResponse(UUID id, String contentType, long fileSize, Instant createdAt) {
        static ImageResponse from(AssetImage i) {
            return new ImageResponse(i.getId(), i.getContentType(), i.getFileSize(), i.getCreatedAt());
        }
    }

    public record ImageFile(String contentType, Path path) {}

    private final AssetImageRepository images;
    private final AssetRepository assets;
    private final ImageStorage storage;

    public ImageService(AssetImageRepository images, AssetRepository assets, ImageStorage storage) {
        this.images = images;
        this.assets = assets;
        this.storage = storage;
    }

    @Transactional(readOnly = true)
    public List<ImageResponse> list(UUID assetId) {
        requireAsset(assetId);
        return images.findByAssetIdOrderByCreatedAtAsc(assetId).stream().map(ImageResponse::from).toList();
    }

    @Transactional
    public ImageResponse add(UUID assetId, String originalFilename, byte[] content) {
        Asset asset = requireAsset(assetId);
        if (content.length == 0) {
            throw ApiException.invalidField("file", "File is empty");
        }
        if (content.length > MAX_BYTES) {
            throw ApiException.invalidField("file", "File must be at most 10 MB");
        }
        String type = detectType(content);
        if (type == null) {
            throw ApiException.invalidField("file", "Only JPEG, PNG and WebP images are supported");
        }
        if (images.countByAssetId(assetId) >= MAX_IMAGES) {
            throw new ApiException(HttpStatus.CONFLICT, "IMAGE_LIMIT_REACHED",
                    "An asset can have at most " + MAX_IMAGES + " photos");
        }
        String key = assetId + "/" + UUID.randomUUID() + "." + extension(type);
        storage.save(key, content);
        String name = originalFilename == null || originalFilename.length() <= 255 ? originalFilename
                : originalFilename.substring(originalFilename.length() - 255);
        return ImageResponse.from(images.saveAndFlush(new AssetImage(asset, key, name, type, content.length)));
    }

    @Transactional(readOnly = true)
    public ImageFile open(UUID imageId) {
        AssetImage image = requireImage(imageId);
        Path path = storage.resolve(image.getObjectKey());
        if (!Files.isRegularFile(path)) {
            throw ApiException.notFound("Image file");
        }
        return new ImageFile(image.getContentType(), path);
    }

    @Transactional
    public void delete(UUID imageId) {
        AssetImage image = requireImage(imageId);
        images.delete(image);
        storage.deleteAfterCommit(List.of(image.getObjectKey()));
    }

    private Asset requireAsset(UUID id) {
        return assets.findByIdAndDeletedAtIsNull(id).orElseThrow(() -> ApiException.notFound("Asset"));
    }

    private AssetImage requireImage(UUID id) {
        return images.findById(id).filter(i -> !i.getAsset().isDeleted())
                .orElseThrow(() -> ApiException.notFound("Image"));
    }

    /** 依檔案內容判斷格式，不相信上傳時宣稱的 Content-Type。 */
    static String detectType(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    public static String extension(String contentType) {
        return switch (contentType) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> "jpg";
        };
    }
}
