package com.example.computeruse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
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
    val lastEventAtMs: Long = 0L
)

data class Point2F(val x: Float, val y: Float)

data class TypingChunk(val cumulativeText: String, val delayMs: Long)

object HumanGestureMath {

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
        val midX = (startX + endX) / 2f
        val midY = (startY + endY) / 2f
        val dx = endX - startX
        val dy = endY - startY
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < 1f || curveOffsetPx == 0f) return Point2F(midX, midY)
        val nx = -dy / dist
        val ny = dx / dist
        return Point2F(
            x = (midX + nx * curveOffsetPx).coerceAtLeast(1f),
            y = (midY + ny * curveOffsetPx).coerceAtLeast(1f)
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
        val r0 = startRadius.coerceIn(20f, 900f)
        val r1 = endRadius.coerceIn(20f, 900f)
        val dx0 = r0 * 0.7071f
        val dy0 = r0 * 0.7071f
        val dx1 = r1 * 0.7071f
        val dy1 = r1 * 0.7071f
        val finger1 = Point2F((centerX - dx0).coerceAtLeast(1f), (centerY + dy0).coerceAtLeast(1f)) to
            Point2F((centerX - dx1).coerceAtLeast(1f), (centerY + dy1).coerceAtLeast(1f))
        val finger2 = Point2F((centerX + dx0).coerceAtLeast(1f), (centerY - dy0).coerceAtLeast(1f)) to
            Point2F((centerX + dx1).coerceAtLeast(1f), (centerY - dy1).coerceAtLeast(1f))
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
                addedChar == '.' || addedChar == ',' || addedChar == '\n' -> 75L
                addedChar == ' ' -> 45L
                else -> 28L + (next % 19L)
            }
            chunks.add(TypingChunk(cumulative, if (next < textToType.length) pauseMs else 0L))
            cursor = next
        }
        return chunks
    }
}

class ArchCodeAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _runtimeState.update {
            it.copy(
                isServiceBound = true,
                isEnabledInSettings = true,
                activePackage = rootInActiveWindow?.packageName?.toString().orEmpty(),
                lastEventAtMs = System.currentTimeMillis()
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
            ?: rootInActiveWindow?.packageName?.toString()
            ?: ""
        val cls = event?.className?.toString().orEmpty()
        val imeWin = runCatching { ImeKeyboardController.findImeWindow(this) }.getOrNull()
        val imePkg = imeWin?.root?.packageName?.toString().orEmpty()
        _runtimeState.update {
            it.copy(
                isServiceBound = true,
                activePackage = if (pkg.isNotBlank() && !ImeKeyboardMath.isImePackage(pkg)) pkg else it.activePackage,
                activeClassName = if (cls.isNotBlank()) cls else it.activeClassName,
                isImeVisible = imeWin != null,
                imePackage = imePkg,
                lastEventAtMs = System.currentTimeMillis()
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

    suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long = 65L): Boolean {
        val jitterX = if (durationMs < 200L) (Random.nextFloat() * 2f - 1f) else 0f
        val jitterY = if (durationMs < 200L) (Random.nextFloat() * 2f - 1f) else 0f
        val path = Path().apply {
            moveTo((x + jitterX).coerceAtLeast(1f), (y + jitterY).coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 1500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    suspend fun dispatchDoubleTapGesture(x: Float, y: Float, intervalMs: Long = 105L): Boolean {
        val firstOk = dispatchTapGesture(x, y, 55L)
        if (!firstOk) return false
        delay(intervalMs.coerceIn(60L, 260L))
        return dispatchTapGesture(x, y, 55L)
    }

    suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 360L,
        curved: Boolean = true
    ): Boolean {
        val sx = startX.coerceAtLeast(1f)
        val sy = startY.coerceAtLeast(1f)
        val ex = endX.coerceAtLeast(1f)
        val ey = endY.coerceAtLeast(1f)
        val path = Path().apply {
            moveTo(sx, sy)
            if (curved) {
                val side = if (Random.nextBoolean()) 1f else -1f
                val offset = side * (Random.nextFloat() * 14f + 8f)
                val ctrl = HumanGestureMath.computeCurveControlPoint(sx, sy, ex, ey, offset)
                quadTo(ctrl.x, ctrl.y, ex, ey)
            } else {
                lineTo(ex, ey)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(90L, 2500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    suspend fun dispatchDragGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        holdMs: Long = 320L,
        moveMs: Long = 520L
    ): Boolean {
        val sx = startX.coerceAtLeast(1f)
        val sy = startY.coerceAtLeast(1f)
        val ex = endX.coerceAtLeast(1f)
        val ey = endY.coerceAtLeast(1f)
        val safeHold = holdMs.coerceIn(120L, 1200L)
        val safeMove = moveMs.coerceIn(150L, 2000L)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val holdPath = Path().apply { moveTo(sx, sy) }
            val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, safeHold, true)
            val holdGesture = GestureDescription.Builder().addStroke(holdStroke).build()
            if (!awaitGesture(holdGesture)) return false

            val movePath = Path().apply {
                moveTo(sx, sy)
                val ctrl = HumanGestureMath.computeCurveControlPoint(sx, sy, ex, ey, 14f)
                quadTo(ctrl.x, ctrl.y, ex, ey)
            }
            val moveStroke = holdStroke.continueStroke(movePath, 0L, safeMove, false)
            val moveGesture = GestureDescription.Builder().addStroke(moveStroke).build()
            awaitGesture(moveGesture)
        } else {
            dispatchSwipeGesture(sx, sy, ex, ey, safeHold + safeMove, curved = true)
        }
    }

    suspend fun dispatchPinchGesture(
        centerX: Float,
        centerY: Float,
        zoomIn: Boolean,
        distancePx: Float = 220f,
        durationMs: Long = 420L
    ): Boolean {
        val startRadius = if (zoomIn) 65f else distancePx.coerceIn(120f, 480f)
        val endRadius = if (zoomIn) distancePx.coerceIn(120f, 480f) else 65f
        val (f1, f2) = HumanGestureMath.computePinchEndpoints(centerX, centerY, startRadius, endRadius)
        val p1 = Path().apply {
            moveTo(f1.first.x, f1.first.y)
            lineTo(f1.second.x, f1.second.y)
        }
        val p2 = Path().apply {
            moveTo(f2.first.x, f2.first.y)
            lineTo(f2.second.x, f2.second.y)
        }
        val dur = durationMs.coerceIn(160L, 1800L)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, dur))
            .addStroke(GestureDescription.StrokeDescription(p2, 0L, dur))
            .build()
        return awaitGesture(gesture)
    }

    private suspend fun awaitGesture(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    fun rootOrWindowRoot(): AccessibilityNodeInfo? {
        rootInActiveWindow?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            windows?.firstOrNull { it.isActive && it.root != null }?.root?.let { return it }
        }
        return null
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
