package icdf.sndc.ims.ui.navigation.ar

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.ar.core.ArCoreApk
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.UnavailableException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** ARCore 的狀態（給畫面顯示用）。 */
enum class ArStatus {
    /** 正在啟動相機／安裝 Google Play Services for AR。 */
    STARTING,
    /** 動作追蹤正常。 */
    TRACKING,
    /** 曾經追蹤、現在中斷（畫面太暗、移動太快、鏡頭被遮住）。 */
    LOST,
    /** 裝置不支援 ARCore。 */
    UNSUPPORTED,
    /** 使用者拒絕安裝 Google Play Services for AR。 */
    INSTALL_DECLINED,
    ERROR,
}

/** 要放進 ARCore 圖片資料庫的圖卡。 */
class ArMarkerImage(val id: String, val bitmap: Bitmap, val widthM: Float)

/** AR 畫面回報的事件；在 GL 執行緒呼叫，實作必須是執行緒安全的。 */
interface ArFrameListener {
    fun onArStatus(status: ArStatus)

    /** 相機在 AR 世界的水平位置（公尺）。只在追蹤正常時呼叫。 */
    fun onCameraPose(x: Double, z: Double)

    /** 完整追蹤到一張圖卡：中心位置 (x, z) 與法線（從卡面朝外）的水平分量 (nx, nz)。 */
    fun onImageDetected(id: String, x: Double, z: Double, nx: Double, nz: Double)

    /** 圖卡無法加入資料庫（例如圖片特徵太少）。 */
    fun onMarkerRejected(id: String, reason: String) = Unit
}

/**
 * 全螢幕的 ARCore 相機畫面，並把相機位置、偵測到的圖卡回報給 [listener]。
 * 呼叫前必須已取得相機權限。只負責 ARCore；導航邏輯在 ViewModel。
 */
@Composable
fun ArCameraView(images: List<ArMarkerImage>, listener: ArFrameListener, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember(images) { ArSessionHolder(context, images, listener) }
    val glView = remember(holder) {
        GLSurfaceView(context).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(holder.renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            holder.rotationOf = { display?.rotation ?: Surface.ROTATION_0 }
        }
    }
    DisposableEffect(lifecycleOwner, holder) {
        fun resume() {
            if (holder.resume(context.findActivity())) glView.onResume()
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resume()
                Lifecycle.Event.ON_PAUSE -> { glView.onPause(); holder.pause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resume()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView.onPause()
            holder.close()
        }
    }
    AndroidView(factory = { glView }, modifier = modifier)
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** ARCore Session 的生命週期與每一幀的處理。 */
private class ArSessionHolder(
    private val context: Context,
    private val images: List<ArMarkerImage>,
    private val listener: ArFrameListener,
) {
    @Volatile private var session: Session? = null
    private var installRequested = false
    var rotationOf: () -> Int = { Surface.ROTATION_0 }
    val renderer = FrameRenderer()

    /** @return Session 已開始（可以開始繪製）。 */
    fun resume(activity: Activity?): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false
        if (session == null) {
            try {
                if (activity != null) {
                    // 第一次會跳出 Google Play Services for AR 的安裝／更新畫面；回來後 onResume 會再進來
                    val install = ArCoreApk.getInstance().requestInstall(activity, !installRequested)
                    if (install == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                        installRequested = true
                        listener.onArStatus(ArStatus.STARTING)
                        return false
                    }
                }
                session = Session(context).also { configure(it) }
            } catch (e: UnavailableUserDeclinedInstallationException) {
                listener.onArStatus(ArStatus.INSTALL_DECLINED)
                return false
            } catch (e: UnavailableException) {
                Log.w(TAG, "ARCore unavailable", e)
                listener.onArStatus(ArStatus.UNSUPPORTED)
                return false
            } catch (e: Exception) {
                Log.e(TAG, "ARCore session failed", e)
                listener.onArStatus(ArStatus.ERROR)
                return false
            }
        }
        return try {
            session?.resume()
            listener.onArStatus(ArStatus.STARTING)
            true
        } catch (e: Exception) {
            Log.e(TAG, "ARCore resume failed", e)
            listener.onArStatus(ArStatus.ERROR)
            session?.close()
            session = null
            false
        }
    }

    fun pause() {
        session?.pause()
    }

    fun close() {
        session?.close()
        session = null
    }

    private fun configure(s: Session) {
        val db = AugmentedImageDatabase(s)
        for (img in images) {
            try {
                db.addImage(img.id, img.bitmap, img.widthM)
            } catch (e: Exception) {
                Log.w(TAG, "marker ${img.id} rejected", e)
                listener.onMarkerRejected(img.id, e.message ?: e.javaClass.simpleName)
            }
        }
        val config = Config(s)
        config.setAugmentedImageDatabase(db)
        config.setUpdateMode(Config.UpdateMode.LATEST_CAMERA_IMAGE)
        config.setFocusMode(Config.FocusMode.AUTO)
        config.setPlaneFindingMode(Config.PlaneFindingMode.DISABLED)
        config.setLightEstimationMode(Config.LightEstimationMode.DISABLED)
        s.configure(config)
    }

    inner class FrameRenderer : GLSurfaceView.Renderer {
        private val background = ArBackgroundRenderer()
        private var textureSession: Session? = null
        private var geometryChanged = true
        private var width = 0
        private var height = 0
        private var wasTracking = false
        private var lastStatus: ArStatus? = null
        private val lastImageReport = HashMap<String, Long>()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            background.createOnGlThread()
            textureSession = null
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            GLES20.glViewport(0, 0, w, h)
            width = w
            height = h
            geometryChanged = true
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            val s = session ?: return
            if (textureSession !== s) {
                s.setCameraTextureName(background.textureId)
                textureSession = s
                geometryChanged = true
            }
            if (geometryChanged && width > 0) {
                s.setDisplayGeometry(rotationOf(), width, height)
                geometryChanged = false
            }
            val frame = try {
                s.update()
            } catch (e: Exception) {
                return // Session 暫停中、相機暫時無法使用
            }
            background.draw(frame)

            val camera = frame.camera
            if (camera.trackingState == TrackingState.TRACKING) {
                wasTracking = true
                status(ArStatus.TRACKING)
                val p = camera.pose
                listener.onCameraPose(p.tx().toDouble(), p.tz().toDouble())
            } else {
                status(if (wasTracking) ArStatus.LOST else ArStatus.STARTING)
            }

            val now = SystemClock.elapsedRealtime()
            for (img in frame.getUpdatedTrackables(AugmentedImage::class.java)) {
                if (img.trackingState != TrackingState.TRACKING || img.trackingMethod != AugmentedImage.TrackingMethod.FULL_TRACKING) continue
                val last = lastImageReport[img.name] ?: 0L
                if (now - last < IMAGE_REPORT_INTERVAL_MS) continue
                lastImageReport[img.name] = now
                val pose = img.centerPose
                val normal = pose.yAxis // 從卡面朝外
                listener.onImageDetected(img.name, pose.tx().toDouble(), pose.tz().toDouble(), normal[0].toDouble(), normal[2].toDouble())
            }
        }

        private fun status(s: ArStatus) {
            if (s != lastStatus) {
                lastStatus = s
                listener.onArStatus(s)
            }
        }
    }

    private companion object {
        const val TAG = "ArNav"
        /** 同一張圖卡持續被追蹤時，重新校正的間隔。 */
        const val IMAGE_REPORT_INTERVAL_MS = 1000L
    }
}
