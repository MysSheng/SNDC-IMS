package icdf.sndc.ims.asset;

import icdf.sndc.ims.asset.AssetDtos.ExportRequest;
import icdf.sndc.ims.asset.AssetDtos.WriteOffRequest;
import icdf.sndc.ims.asset.AssetImportDtos.ImportPreview;
import icdf.sndc.ims.asset.AssetImportDtos.ImportResult;
import icdf.sndc.ims.common.ApiException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** ICDF 資產檔的匯入、匯出，以及附照片的 ZIP 與報銷清單。只開放 ADMIN（見 SecurityConfig）。 */
@RestController
@RequestMapping("/api/v1/assets")
public class AssetTransferController {

    static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final AssetImportService importService;
    private final AssetExportService exportService;

    public AssetTransferController(AssetImportService importService, AssetExportService exportService) {
        this.importService = importService;
        this.exportService = exportService;
    }

    /** 上傳 .xlsx／.xls／.csv 並檢查；不寫入資料庫。 */
    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ImportPreview preview(@AuthenticationPrincipal Jwt jwt,
                                 @RequestPart("file") MultipartFile file) throws IOException {
        if (file.getSize() > AssetImportService.MAX_FILE_BYTES) {
            throw ApiException.invalidField("file", "File must be at most 10 MB");
        }
        return importService.preview(userId(jwt), file.getOriginalFilename(), file.getBytes());
    }

    /**
     * 以預覽過的檔案內容完整覆蓋本地資料；任一筆失敗則整批不寫入。
     * 本地有尚未審核的變更時，必須帶 overwritePending=true 表示使用者已確認要覆蓋。
     */
    @PostMapping("/import/{token}/confirm")
    public ImportResult confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID token,
                                @RequestParam(defaultValue = "false") boolean overwritePending) {
        return importService.confirm(userId(jwt), token, overwritePending);
    }

    @DeleteMapping("/import/{token}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID token) {
        importService.discard(userId(jwt), token);
    }

    /** 匯出 ICDF 格式（29 欄）的 .xlsx 或 .csv。 */
    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@Valid @RequestBody ExportRequest request) {
        return file(exportService.export(request));
    }

    /** 匯出 ZIP：同一份 .xlsx，加上照片（財產編號_1.jpg…）。邊讀邊送，不把所有照片載入記憶體。 */
    @PostMapping("/export/photos")
    public void exportPhotos(@Valid @RequestBody ExportRequest request, HttpServletResponse response) throws IOException {
        AssetExportService.PhotoBundle bundle = exportService.photoBundle(request);
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, attachment(bundle.fileName()));
        exportService.writeZip(bundle, response.getOutputStream());
    }

    /** 報銷：把資產改為「已報銷」並回傳報銷清單 .xlsx。 */
    @PostMapping("/export/write-off")
    public ResponseEntity<byte[]> exportWriteOff(@Valid @RequestBody WriteOffRequest request) {
        return file(exportService.writeOff(request));
    }

    private static ResponseEntity<byte[]> file(AssetExportService.ExportFile f) {
        return ResponseEntity.ok()
                .contentType(f.fileName().endsWith(".csv") ? CSV : XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(f.fileName()))
                .body(f.content());
    }

    private static String attachment(String fileName) {
        return ContentDisposition.attachment().filename(fileName, StandardCharsets.UTF_8).build().toString();
    }

    private static UUID userId(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
