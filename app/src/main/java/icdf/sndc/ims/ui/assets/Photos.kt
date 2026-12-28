package icdf.sndc.ims.ui.assets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import icdf.sndc.ims.ui.common.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

const val MAX_PHOTOS = 10

/** 一張照片；image 為 null 代表還在下載。 */
data class PhotoItem(val key: String, val image: ImageBitmap?)

object PhotoTools {
    private const val MAX_SIDE = 2048
    private const val DISPLAY_SIDE = 1280
    private const val QUALITY = 85

    /** 讀取手機上的照片，轉正方向並縮小成 JPEG（長邊最多 2048）；無法讀取時回傳 null。 */
    suspend fun compress(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = max(info.size.width, info.size.height)
                if (side > MAX_SIDE) {
                    val scale = MAX_SIDE.toFloat() / side
                    decoder.setTargetSize(
                        max(1, (info.size.width * scale).toInt()),
                        max(1, (info.size.height * scale).toInt()),
                    )
                }
            }
            ByteArrayOutputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
                out.toByteArray()
            }
        }.getOrNull()
    }

    /** 解碼成顯示用的大小，避免 10 張原圖同時占用記憶體。 */
    suspend fun decode(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= DISPLAY_SIDE) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.asImageBitmap()
    }
}

/** 照片列：點照片放大；canEdit 時可拍照、從相簿加入或移除。 */
@Composable
fun PhotoSection(
    photos: List<PhotoItem>,
    canEdit: Boolean,
    busy: Boolean,
    onAdd: (List<ByteArray>) -> Unit,
    onRemove: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var viewing by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 開啟相機期間 App 可能被系統回收，因此保存檔名
    var cameraFile by rememberSaveable { mutableStateOf<String?>(null) }
    val room = MAX_PHOTOS - photos.size

    fun add(uris: List<Uri>, cleanup: File? = null) {
        if (uris.isEmpty()) return
        reading = true
        error = null
        scope.launch {
            val loaded = uris.map { PhotoTools.compress(context, it) }
            cleanup?.delete()
            reading = false
            val failed = loaded.count { it == null }
            if (failed > 0) error = tr("有 $failed 張照片無法讀取。", "$failed photo(s) could not be read.")
            loaded.filterNotNull().takeIf { it.isNotEmpty() }?.let(onAdd)
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) { uris ->
        if (uris.size > room) error = tr("最多 $MAX_PHOTOS 張，只加入前 $room 張。", "At most $MAX_PHOTOS photos; only the first $room were added.")
        val message = error
        add(uris.take(max(0, room)))
        error = message
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile?.let { File(photoDir(context), it) }
        cameraFile = null
        if (ok && file != null) add(listOf(photoUri(context, file)), cleanup = file) else file?.delete()
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("照片（${photos.size}／$MAX_PHOTOS）", "Photos (${photos.size}/$MAX_PHOTOS)"), style = MaterialTheme.typography.labelLarge)
        if (photos.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                photos.forEach { p ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.size(104.dp).clickable { viewing = p.key },
                    ) {
                        if (p.image != null) {
                            Image(p.image, contentDescription = tr("資產照片", "Asset photo"), contentScale = ContentScale.Crop)
                        } else {
                            Box(contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                        }
                    }
                }
            }
        } else if (!canEdit) {
            Text(tr("沒有照片", "No photos"), style = MaterialTheme.typography.bodyMedium)
        }
        if (canEdit) {
            val enabled = !busy && !reading && room > 0
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = {
                        val name = "photo-${System.currentTimeMillis()}.jpg"
                        cameraFile = name
                        runCatching { camera.launch(photoUri(context, File(photoDir(context), name))) }
                            .onFailure { cameraFile = null; error = tr("找不到相機 App。", "No camera app found.") }
                    },
                    enabled = enabled,
                ) { Text(tr("拍照", "Take photo")) }
                OutlinedButton(
                    onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = enabled,
                ) { Text(tr("從相簿選擇", "From gallery")) }
                if (busy || reading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }

    photos.firstOrNull { it.key == viewing }?.let { p ->
        var confirming by remember(p.key) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = if (confirming) { { Text(tr("移除這張照片？", "Remove this photo?")) } } else null,
            text = {
                if (p.image != null) {
                    Image(
                        p.image, contentDescription = tr("資產照片", "Asset photo"), contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                    )
                } else {
                    CircularProgressIndicator()
                }
            },
            confirmButton = {
                TextButton(onClick = { viewing = null }) { Text(if (confirming) tr("取消", "Cancel") else tr("關閉", "Close")) }
            },
            dismissButton = {
                if (canEdit) {
                    TextButton(
                        onClick = { if (confirming) { viewing = null; onRemove(p.key) } else confirming = true },
                        enabled = !busy,
                    ) {
                        Text(if (confirming) tr("確定移除", "Remove") else tr("移除照片", "Remove photo"), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
}

private fun photoDir(context: Context) = File(context.cacheDir, "photos").apply { mkdirs() }

private fun photoUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)
