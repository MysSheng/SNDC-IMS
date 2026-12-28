package icdf.sndc.ims.image;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/** 把照片存在伺服器的資料夾。object key 由後端產生（資產 ID／照片 ID.副檔名），不使用上傳的檔名。 */
@Component
public class ImageStorage {

    private static final Logger log = LoggerFactory.getLogger(ImageStorage.class);

    private final Path root;

    public ImageStorage(@Value("${app.image-storage-path}") String path) {
        this.root = Path.of(path).toAbsolutePath().normalize();
    }

    /** 寫入檔案；外層交易若 rollback，會把檔案移除。 */
    public void save(String key, byte[] content) {
        Path p = resolve(key);
        try {
            Files.createDirectories(p.getParent());
            Files.write(p, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        deleteNow(key);
                    }
                }
            });
        }
    }

    public Path resolve(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("Invalid object key");
        }
        return p;
    }

    /** 交易成功後才刪除檔案，避免 rollback 後資料還在、照片卻不見。 */
    public void deleteAfterCommit(Collection<String> keys) {
        List<String> copy = List.copyOf(keys);
        if (copy.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            copy.forEach(this::deleteNow);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                copy.forEach(ImageStorage.this::deleteNow);
            }
        });
    }

    private void deleteNow(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            log.warn("Could not delete image file {}: {}", key, e.getMessage());
        }
    }
}
