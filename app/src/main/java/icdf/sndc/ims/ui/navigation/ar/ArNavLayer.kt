package icdf.sndc.ims.ui.navigation.ar

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import icdf.sndc.ims.ui.common.tr

/**
 * AR 模式的背景：先確認相機權限，再顯示 ARCore 相機畫面。
 * 權限被拒時回報 [onCameraPermission]（ViewModel 會改用平面導航）。
 */
@Composable
fun ArNavLayer(
    cameraGranted: Boolean?,
    images: List<ArMarkerImage>,
    listener: ArFrameListener,
    onCameraPermission: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onCameraPermission(it) }
    LaunchedEffect(cameraGranted) {
        if (cameraGranted == null) {
            val has = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (has) onCameraPermission(true) else launcher.launch(Manifest.permission.CAMERA)
        }
    }
    Box(modifier.background(Color.Black)) {
        if (cameraGranted == true) ArCameraView(images, listener, Modifier.fillMaxSize())
    }
}

/** 還沒掃到圖卡時，畫面中央的提示。 */
@Composable
fun ArScanPrompt(status: ArStatus, message: String?, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.widthIn(max = 320.dp),
        shape = MaterialTheme.shapes.large,
        color = Color.Black.copy(alpha = 0.6f),
        contentColor = Color.White,
    ) {
        Column(
            Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (status == ArStatus.STARTING) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(32.dp))
            else Icon(Icons.Filled.QrCodeScanner, contentDescription = null, modifier = Modifier.size(40.dp))
            Text(
                when (status) {
                    ArStatus.STARTING -> tr("正在啟動相機…", "Starting the camera…")
                    ArStatus.LOST -> tr("追蹤中斷，請慢慢移動手機或重新掃描圖卡", "Tracking lost. Move slowly or scan a card again")
                    else -> tr("請掃描你身邊的圖卡", "Scan a nearby location card")
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                message ?: tr("將圖卡完整放進畫面中，保持手機穩定", "Keep the whole card in view and hold the phone steady"),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}
