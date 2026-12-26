package com.example.computeruse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import com.example.agent.AgentRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.abs

data class ScreenCaptureState(
    val isCaptureActive: Boolean = false,
    val lastCapturePath: String = "",
    val lastCapturePreviewUrl: String = "",
    val lastCaptureWidth: Int = 0,
    val lastCaptureHeight: Int = 0,
    val lastCaptureAtMs: Long = 0L,
    val lastDiffPercent: Double = 0.0,
    val errorMessage: String? = null
)

object ScreenCaptureManager {
    private val _state = MutableStateFlow(ScreenCaptureState())
    val state: StateFlow<ScreenCaptureState> = _state.asStateFlow()

    @Volatile
    private var activeReader: ImageReader? = null

    @Volatile
    private var activeProjection: MediaProjection? = null

    @Volatile
    private var lastSampledSignature: IntArray? = null

    fun attachSession(reader: ImageReader, projection: MediaProjection) {
        activeReader = reader
        activeProjection = projection
        _state.update {
            it.copy(
                isCaptureActive = true,
                errorMessage = null
            )
        }
    }

    fun detachSession() {
        activeReader = null
        activeProjection = null
        _state.update {
            it.copy(isCaptureActive = false)
        }
    }

    fun onCaptureError(message: String) {
        _state.update {
            it.copy(isCaptureActive = false, errorMessage = message)
        }
    }

    fun stopCapture(context: Context) {
        ScreenCaptureService.stop(context)
        detachSession()
    }

    suspend fun captureScreen(context: Context, port: Int = 8082): String = withContext(Dispatchers.IO) {
        val reader = activeReader
        var captureSource = "media_projection"
        val bitmap: Bitmap = if (reader != null && activeProjection != null) {
            var image: Image? = null
            for (attempt in 0 until 10) {
                image = runCatching { reader.acquireLatestImage() }.getOrNull()
                if (image != null) break
                delay(16)
            }

            if (image == null) {
                val existingPath = _state.value.lastCapturePath
                if (existingPath.isNotBlank() && File(existingPath).exists()) {
                    return@withContext JSONObject().apply {
                        put("ok", true)
                        put("source", "media_projection_cached")
                        put("reused_latest_frame", true)
                        put("path", ".captures/${File(existingPath).name}")
                        put("preview_url", _state.value.lastCapturePreviewUrl)
                        put("width", _state.value.lastCaptureWidth)
                        put("height", _state.value.lastCaptureHeight)
                        put("diff_percent", 0.0)
                        put("timestamp_ms", _state.value.lastCaptureAtMs)
                    }.toString(2)
                }
                return@withContext JSONObject().apply {
                    put("ok", false)
                    put("error", "No screen frame available yet from MediaProjection buffer. Try again in a moment.")
                }.toString(2)
            }

            try {
                imageToBitmap(image)
            } finally {
                image.close()
            }
        } else {
            val svc = ArchCodeAccessibilityService.instance
            val a11yBmp = svc?.captureScreenshotBitmap(maxDimension = 1080)
            if (a11yBmp != null) {
                captureSource = "accessibility_take_screenshot"
                a11yBmp
            } else {
                val hint = if (svc == null) {
                    "Enable Accessibility Service 'ArchCode Computer Use' (works on Android 11+ with no popup) or tap 'Grant Screen Capture' in Control Hub."
                } else {
                    "Accessibility screenshot unavailable (check Android 11+ and unlocked screen). Tap 'Grant Screen Capture' in Control Hub to use MediaProjection."
                }
                return@withContext JSONObject().apply {
                    put("ok", false)
                    put("error", hint)
                    put("requires_permission", "ACCESSIBILITY_OR_MEDIA_PROJECTION")
                }.toString(2)
            }
        }

        val sig = computeFrameSignature(bitmap)
        val prevSig = lastSampledSignature
        val diffPct = if (prevSig != null) compareSignatures(prevSig, sig) else 100.0
        lastSampledSignature = sig

        val capturesDir = File(context.filesDir, "agent_workspace/.captures").apply { mkdirs() }
        pruneOldCaptures(capturesDir)
        val fileName = "screen_${System.currentTimeMillis()}.png"
        val outFile = File(capturesDir, fileName)
        val saved = runCatching {
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 90, fos)
            }
        }.getOrDefault(false)
        if (!saved) {
            return@withContext JSONObject().apply {
                put("ok", false)
                put("error", "Failed to save captured screenshot to app storage.")
            }.toString(2)
        }

        val previewUrl = "http://127.0.0.1:$port/preview/.captures/$fileName"
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                isCaptureActive = true,
                lastCapturePath = outFile.absolutePath,
                lastCapturePreviewUrl = previewUrl,
                lastCaptureWidth = bitmap.width,
                lastCaptureHeight = bitmap.height,
                lastCaptureAtMs = now,
                lastDiffPercent = diffPct,
                errorMessage = null
            )
        }
        AgentRepository.bumpWorkspaceVersion()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? android.view.WindowManager
        val realW: Int
        val realH: Int
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && wm != null) {
            val b = wm.currentWindowMetrics.bounds
            realW = b.width().coerceAtLeast(bitmap.width)
            realH = b.height().coerceAtLeast(bitmap.height)
        } else {
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            wm?.defaultDisplay?.getRealMetrics(dm)
            realW = dm.widthPixels.coerceAtLeast(bitmap.width)
            realH = dm.heightPixels.coerceAtLeast(bitmap.height)
        }
        val scaleX = if (bitmap.width > 0) realW.toDouble() / bitmap.width.toDouble() else 1.0
        val scaleY = if (bitmap.height > 0) realH.toDouble() / bitmap.height.toDouble() else 1.0

        JSONObject().apply {
            put("ok", true)
            put("source", captureSource)
            put("path", ".captures/$fileName")
            put("preview_url", previewUrl)
            put("width", bitmap.width)
            put("height", bitmap.height)
            put("real_screen_width", realW)
            put("real_screen_height", realH)
            put("scale_to_screen_x", String.format(Locale.US, "%.3f", scaleX).toDoubleOrNull() ?: 1.0)
            put("scale_to_screen_y", String.format(Locale.US, "%.3f", scaleY).toDoubleOrNull() ?: 1.0)
            put("tap_coord_note", "ui.tap expects real_screen pixels (multiply screenshot coordinates by scale_to_screen_x/y), or prefer ui.tap with text/view_id from ui.get_hierarchy.")
            put("diff_percent", String.format(Locale.US, "%.2f", diffPct).toDoubleOrNull() ?: 0.0)
            put("screen_changed", diffPct >= 1.5)
            put("timestamp_ms", now)
        }.toString(2)
    }

    fun loadLatestCaptureBitmap(maxDimension: Int = 1024): Bitmap? {
        val path = _state.value.lastCapturePath
        if (path.isBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        val maxSide = maxOf(decoded.width, decoded.height)
        if (maxSide <= maxDimension) return decoded
        val scale = maxDimension.toFloat() / maxSide.toFloat()
        return Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val rawBmp = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        rawBmp.copyPixelsFromBuffer(buffer)
        return if (rawBmp.width != image.width) {
            Bitmap.createBitmap(rawBmp, 0, 0, image.width, image.height).also { rawBmp.recycle() }
        } else {
            rawBmp
        }
    }

    private fun computeFrameSignature(bmp: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bmp, 16, 16, true)
        val pixels = IntArray(256)
        small.getPixels(pixels, 0, 16, 0, 0, 16, 16)
        small.recycle()
        return IntArray(256) { i ->
            val p = pixels[i]
            (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3
        }
    }

    private fun compareSignatures(a: IntArray, b: IntArray): Double {
        if (a.size != b.size || a.isEmpty()) return 100.0
        var totalDiff = 0L
        for (i in a.indices) {
            totalDiff += abs(a[i] - b[i])
        }
        return (totalDiff.toDouble() / (a.size * 255.0)) * 100.0
    }

    private fun pruneOldCaptures(dir: File) {
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        files.drop(12).forEach { runCatching { it.delete() } }
    }
}
