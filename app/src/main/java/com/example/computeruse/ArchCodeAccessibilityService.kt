package com.example.computeruse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.random.Random

data class AccessibilityRuntimeState(
    val isServiceBound: Boolean = false,
    val isEnabledInSettings: Boolean = false,
    val activePackage: String = "",
    val activeClassName: String = "",
    val isImeVisible: Boolean = false,
    val imePackage: String = "",
    val lastEventAtMs: Long = 0L,
    val lastGestureError: String = ""
)

data class GestureDispatchResult(
    val ok: Boolean,
    val reason: String = "completed"
)

data class Point2F(val x: Float, val y: Float)

data class TypingChunk(val cumulativeText: String, val delayMs: Long)

object HumanGestureMath {

    private fun finiteOr(value: Float, fallback: Float): Float =
        if (value.isFinite()) value else fallback

    /**
     * Clamps gesture coordinates strictly inside display bounds so Android's
     * GestureDescription dispatcher does not reject or cancel edge taps.
     */
    fun clampPointToScreen(
        x: Float,
        y: Float,
        screenWidthPx: Int,
        screenHeightPx: Int
    ): Point2F {
        val maxX = (screenWidthPx - 2).coerceAtLeast(2).toFloat()
        val maxY = (screenHeightPx - 2).coerceAtLeast(2).toFloat()
        return Point2F(
            x = finiteOr(x, 1f).coerceIn(1f, maxX),
            y = finiteOr(y, 1f).coerceIn(1f, maxY)
        )
    }

    /**
     * Generates a slightly curved quadratic Bezier control point perpendicular to the line
     * between start and end, mimicking natural human thumb/finger swipe arcs.
     */
    fun computeCurveControlPoint(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        curveOffsetPx: Float
    ): Point2F {
        val sx = finiteOr(startX, 1f)
        val sy = finiteOr(startY, 1f)
        val ex = finiteOr(endX, 1f)
        val ey = finiteOr(endY, 1f)
        val safeOffset = finiteOr(curveOffsetPx, 0f)
        val midX = (sx + ex) / 2f
        val midY = (sy + ey) / 2f
        val dx = ex - sx
        val dy = ey - sy
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!dist.isFinite() || dist < 1f || safeOffset == 0f) {
            return Point2F(midX.coerceAtLeast(1f), midY.coerceAtLeast(1f))
        }
        val nx = -dy / dist
        val ny = dx / dist
        return Point2F(
            x = (midX + nx * safeOffset).coerceAtLeast(1f),
            y = (midY + ny * safeOffset).coerceAtLeast(1f)
        )
    }

    /**
     * Computes two-finger pinch start and end endpoints centered at (centerX, centerY).
     */
    fun computePinchEndpoints(
        centerX: Float,
        centerY: Float,
        startRadius: Float,
        endRadius: Float
    ): Pair<Pair<Point2F, Point2F>, Pair<Point2F, Point2F>> {
        val cx = finiteOr(centerX, 1f)
        val cy = finiteOr(centerY, 1f)
        val r0 = finiteOr(startRadius, 65f).coerceIn(20f, 900f)
        val r1 = finiteOr(endRadius, 65f).coerceIn(20f, 900f)
        val dx0 = r0 * 0.7071f
        val dy0 = r0 * 0.7071f
        val dx1 = r1 * 0.7071f
        val dy1 = r1 * 0.7071f
        val finger1 = Point2F((cx - dx0).coerceAtLeast(1f), (cy + dy0).coerceAtLeast(1f)) to
            Point2F((cx - dx1).coerceAtLeast(1f), (cy + dy1).coerceAtLeast(1f))
        val finger2 = Point2F((cx + dx0).coerceAtLeast(1f), (cy - dy0).coerceAtLeast(1f)) to
            Point2F((cx + dx1).coerceAtLeast(1f), (cy - dy1).coerceAtLeast(1f))
        return finger1 to finger2
    }

    /**
     * Plans progressive typing chunks with bounded human-like delays so typing feels natural
     * without timing out on long paragraphs.
     */
    fun buildTypingPlan(
        existingPrefix: String,
        textToType: String,
        humanLike: Boolean,
        maxSteps: Int = 24
    ): List<TypingChunk> {
        if (textToType.isEmpty()) return listOf(TypingChunk(existingPrefix, 0L))
        if (!humanLike || textToType.length <= 1) {
            return listOf(TypingChunk(existingPrefix + textToType, 0L))
        }
        val effectiveSteps = textToType.length.coerceAtMost(maxSteps.coerceAtLeast(1))
        val chunkSize = ((textToType.length + effectiveSteps - 1) / effectiveSteps).coerceAtLeast(1)
        val chunks = mutableListOf<TypingChunk>()
        var cursor = 0
        while (cursor < textToType.length) {
            val next = (cursor + chunkSize).coerceAtMost(textToType.length)
            val cumulative = existingPrefix + textToType.substring(0, next)
            val addedChar = textToType[next - 1]
            val pauseMs = when {
                addedChar == '.' || addedChar == ',' || addedChar == '\n' -> 6L
                addedChar == ' ' -> 4L
                else -> 2L + (next % 3L)
            }
            chunks.add(TypingChunk(cumulative, if (next < textToType.length) pauseMs else 0L))
            cursor = next
        }
        return chunks
    }
}

class ArchCodeAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var lastGestureFailureReason: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _runtimeState.update {
            it.copy(
                isServiceBound = true,
                isEnabledInSettings = true,
                activePackage = rootInActiveWindow?.packageName?.toString().orEmpty(),
                lastEventAtMs = System.currentTimeMillis(),
                lastGestureError = ""
            )
        }
    }

    @Volatile
    private var lastImeCheckAtMs: Long = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val now = System.currentTimeMillis()
        val eventType = event?.eventType ?: 0
        val pkg = event?.packageName?.toString()
            ?: if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) rootInActiveWindow?.packageName?.toString().orEmpty() else ""
        val cls = event?.className?.toString().orEmpty()
        val shouldCheckIme = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || (now - lastImeCheckAtMs >= 150L)
        val cachedImeVisible: Boolean
        val cachedImePkg: String
        if (shouldCheckIme) {
            lastImeCheckAtMs = now
            val imeWin = runCatching { ImeKeyboardController.findImeWindow(this) }.getOrNull()
            cachedImeVisible = imeWin != null
            cachedImePkg = imeWin?.root?.packageName?.toString().orEmpty()
        } else {
            val prev = _runtimeState.value
            cachedImeVisible = prev.isImeVisible
            cachedImePkg = prev.imePackage
        }
        _runtimeState.update {
            it.copy(
                isServiceBound = true,
                activePackage = if (pkg.isNotBlank() && !ImeKeyboardMath.isImePackage(pkg)) pkg else it.activePackage,
                activeClassName = if (cls.isNotBlank()) cls else it.activeClassName,
                isImeVisible = cachedImeVisible,
                imePackage = cachedImePkg,
                lastEventAtMs = now
            )
        }
    }

    override fun onInterrupt() {
        _runtimeState.update { it.copy(isServiceBound = false) }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        _runtimeState.update { it.copy(isServiceBound = false) }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        _runtimeState.update { it.copy(isServiceBound = false) }
        super.onDestroy()
    }

    fun getRealDisplaySize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = DisplayMetrics()
        if (wm != null) {
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            if (dm.widthPixels > 0 && dm.heightPixels > 0) {
                return dm.widthPixels to dm.heightPixels
            }
        }
        val resDm = resources.displayMetrics
        return resDm.widthPixels.coerceAtLeast(360) to resDm.heightPixels.coerceAtLeast(640)
    }

    private fun checkGestureEnvironmentError(): String? {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) {
            return "Screen is turned off. Wake the screen before sending clicks or taps."
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isKeyguardLocked) {
            return "Screen is locked. Unlock the phone first because Android blocks accessibility gestures on the lock screen."
        }
        return null
    }

    suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long = 12L): Boolean =
        dispatchTapGestureDetailed(x, y, durationMs).ok

    suspend fun dispatchTapGestureDetailed(
        x: Float,
        y: Float,
        durationMs: Long = 12L
    ): GestureDispatchResult {
        val (w, h) = getRealDisplaySize()
        val jitterX = if (durationMs in 21L..199L) (Random.nextFloat() * 1.2f - 0.6f) else 0f
        val jitterY = if (durationMs in 21L..199L) (Random.nextFloat() * 1.2f - 0.6f) else 0f
        val pt = HumanGestureMath.clampPointToScreen(x + jitterX, y + jitterY, w, h)
        // Tiny sub-pixel micro-line avoids zero-length paths being dropped on some OEM ROMs/WebViews.
        val path = Path().apply {
            moveTo(pt.x, pt.y)
            lineTo((pt.x + 0.25f).coerceAtMost((w - 1).toFloat()), (pt.y + 0.25f).coerceAtMost((h - 1).toFloat()))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(8L, 1500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGestureDetailed(gesture)
    }

    suspend fun dispatchDoubleTapGesture(x: Float, y: Float, intervalMs: Long = 40L): Boolean {
        val firstOk = dispatchTapGesture(x, y, 12L)
        if (!firstOk) return false
        delay(intervalMs.coerceIn(30L, 260L))
        return dispatchTapGesture(x, y, 12L)
    }

    suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 110L,
        curved: Boolean = false
    ): Boolean {
        val (w, h) = getRealDisplaySize()
        val sPt = HumanGestureMath.clampPointToScreen(startX, startY, w, h)
        val ePt = HumanGestureMath.clampPointToScreen(endX, endY, w, h)
        val path = Path().apply {
            moveTo(sPt.x, sPt.y)
            if (curved) {
                val side = if (Random.nextBoolean()) 1f else -1f
                val offset = side * (Random.nextFloat() * 10f + 5f)
                val ctrl = HumanGestureMath.computeCurveControlPoint(sPt.x, sPt.y, ePt.x, ePt.y, offset)
                val cPt = HumanGestureMath.clampPointToScreen(ctrl.x, ctrl.y, w, h)
                quadTo(cPt.x, cPt.y, ePt.x, ePt.y)
            } else {
                lineTo(ePt.x, ePt.y)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 2500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGestureDetailed(gesture).ok
    }

    suspend fun dispatchDragGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        holdMs: Long = 150L,
        moveMs: Long = 180L
    ): Boolean {
        val (w, h) = getRealDisplaySize()
        val sPt = HumanGestureMath.clampPointToScreen(startX, startY, w, h)
        val ePt = HumanGestureMath.clampPointToScreen(endX, endY, w, h)
        val safeHold = holdMs.coerceIn(80L, 1200L)
        val safeMove = moveMs.coerceIn(60L, 2000L)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val holdPath = Path().apply {
                moveTo(sPt.x, sPt.y)
                lineTo((sPt.x + 0.25f).coerceAtMost((w - 1).toFloat()), sPt.y)
            }
            val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, safeHold, true)
            val holdGesture = GestureDescription.Builder().addStroke(holdStroke).build()
            if (!awaitGestureDetailed(holdGesture).ok) return false

            val movePath = Path().apply {
                moveTo(sPt.x, sPt.y)
                lineTo(ePt.x, ePt.y)
            }
            val moveStroke = holdStroke.continueStroke(movePath, 0L, safeMove, false)
            val moveGesture = GestureDescription.Builder().addStroke(moveStroke).build()
            awaitGestureDetailed(moveGesture).ok
        } else {
            dispatchSwipeGesture(sPt.x, sPt.y, ePt.x, ePt.y, safeHold + safeMove, curved = false)
        }
    }

    suspend fun dispatchPinchGesture(
        centerX: Float,
        centerY: Float,
        zoomIn: Boolean,
        distancePx: Float = 220f,
        durationMs: Long = 140L
    ): Boolean {
        val (w, h) = getRealDisplaySize()
        val startRadius = if (zoomIn) 65f else distancePx.coerceIn(120f, 480f)
        val endRadius = if (zoomIn) distancePx.coerceIn(120f, 480f) else 65f
        val (f1, f2) = HumanGestureMath.computePinchEndpoints(centerX, centerY, startRadius, endRadius)
        val f1s = HumanGestureMath.clampPointToScreen(f1.first.x, f1.first.y, w, h)
        val f1e = HumanGestureMath.clampPointToScreen(f1.second.x, f1.second.y, w, h)
        val f2s = HumanGestureMath.clampPointToScreen(f2.first.x, f2.first.y, w, h)
        val f2e = HumanGestureMath.clampPointToScreen(f2.second.x, f2.second.y, w, h)
        val p1 = Path().apply {
            moveTo(f1s.x, f1s.y)
            lineTo(f1e.x, f1e.y)
        }
        val p2 = Path().apply {
            moveTo(f2s.x, f2s.y)
            lineTo(f2e.x, f2e.y)
        }
        val dur = durationMs.coerceIn(60L, 1800L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, dur))
            .addStroke(GestureDescription.StrokeDescription(p2, 0L, dur))
            .build()
        return awaitGestureDetailed(gesture).ok
    }

    private suspend fun awaitGestureDetailed(gesture: GestureDescription): GestureDispatchResult {
        checkGestureEnvironmentError()?.let { envErr ->
            recordGestureError(envErr)
            return GestureDispatchResult(false, envErr)
        }
        val result = withTimeoutOrNull(3500L) {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine<GestureDispatchResult> { cont ->
                    val dispatched = runCatching {
                        dispatchGesture(
                            gesture,
                            object : GestureResultCallback() {
                                override fun onCompleted(gestureDescription: GestureDescription?) {
                                    if (cont.isActive) cont.resume(GestureDispatchResult(true, "completed"))
                                }

                                override fun onCancelled(gestureDescription: GestureDescription?) {
                                    if (cont.isActive) {
                                        cont.resume(
                                            GestureDispatchResult(
                                                false,
                                                "Gesture cancelled by Android (another touch interrupted it, the window changed, or an overlay blocked input)."
                                            )
                                        )
                                    }
                                }
                            },
                            mainHandler
                        )
                    }.getOrElse { ex ->
                        if (cont.isActive) {
                            cont.resume(
                                GestureDispatchResult(
                                    false,
                                    "dispatchGesture threw ${ex.javaClass.simpleName}: ${ex.message.orEmpty()}"
                                )
                            )
                        }
                        return@suspendCancellableCoroutine
                    }
                    if (!dispatched && cont.isActive) {
                        cont.resume(
                            GestureDispatchResult(
                                false,
                                "Android rejected dispatchGesture (check Accessibility Service 'ArchCode Computer Use' is enabled and not blocked by restricted settings)."
                            )
                        )
                    }
                }
            }
        } ?: GestureDispatchResult(
            false,
            "Gesture callback timed out after 3.5s. Ensure Accessibility Service is bound and the screen is responsive."
        )

        if (result.ok) {
            recordGestureError("")
        } else {
            recordGestureError(result.reason)
        }
        return result
    }

    private fun recordGestureError(msg: String) {
        lastGestureFailureReason = msg
        _runtimeState.update { it.copy(lastGestureError = msg) }
    }

    fun rootOrWindowRoot(): AccessibilityNodeInfo? {
        rootInActiveWindow?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            windows?.firstOrNull { it.isActive && it.root != null }?.root?.let { return it }
        }
        return null
    }

    /**
     * Native zero-popup screenshot fallback supported on Android 11+ (API 30+),
     * including Android 12 / XOS 12. Returns a scaled ARGB_8888 bitmap or null.
     */
    suspend fun captureScreenshotBitmap(maxDimension: Int = 1080): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (checkGestureEnvironmentError() != null) return null
        return withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                val started = runCatching {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val bmp = runCatching {
                                    val buffer = screenshot.hardwareBuffer
                                    try {
                                        val cs = screenshot.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
                                        val hw = Bitmap.wrapHardwareBuffer(buffer, cs)
                                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                                        hw?.recycle()
                                        soft?.let { raw ->
                                            val maxSide = maxOf(raw.width, raw.height)
                                            if (maxSide > maxDimension && maxDimension > 0) {
                                                val scale = maxDimension.toFloat() / maxSide.toFloat()
                                                val scaled = Bitmap.createScaledBitmap(
                                                    raw,
                                                    (raw.width * scale).toInt().coerceAtLeast(1),
                                                    (raw.height * scale).toInt().coerceAtLeast(1),
                                                    true
                                                )
                                                if (scaled !== raw) raw.recycle()
                                                scaled
                                            } else {
                                                raw
                                            }
                                        }
                                    } finally {
                                        buffer.close()
                                    }
                                }.getOrNull()
                                if (cont.isActive) cont.resume(bmp)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                    true
                }.getOrDefault(false)
                if (!started && cont.isActive) cont.resume(null)
            }
        }
    }

    companion object {
        @Volatile
        var instance: ArchCodeAccessibilityService? = null
            private set

        private val _runtimeState = MutableStateFlow(AccessibilityRuntimeState())
        val runtimeState: StateFlow<AccessibilityRuntimeState> = _runtimeState.asStateFlow()

        fun updateEnabledInSettings(enabled: Boolean) {
            _runtimeState.update { it.copy(isEnabledInSettings = enabled) }
        }
    }
}
