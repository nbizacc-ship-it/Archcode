package com.example.computeruse

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

data class AccessibilityRuntimeState(
    val isServiceBound: Boolean = false,
    val isEnabledInSettings: Boolean = false,
    val activePackage: String = "",
    val activeClassName: String = "",
    val lastEventAtMs: Long = 0L
)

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
        _runtimeState.update {
            it.copy(
                isServiceBound = true,
                activePackage = if (pkg.isNotBlank()) pkg else it.activePackage,
                activeClassName = if (cls.isNotBlank()) cls else it.activeClassName,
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
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(30L, 1500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return awaitGesture(gesture)
    }

    suspend fun dispatchSwipeGesture(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 350L
    ): Boolean {
        val path = Path().apply {
            moveTo(startX.coerceAtLeast(1f), startY.coerceAtLeast(1f))
            lineTo(endX.coerceAtLeast(1f), endY.coerceAtLeast(1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(80L, 2500L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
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
