package com.example.computeruse

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class IndexedUiElement(
    val id: Int,
    val label: String,
    val viewId: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val bounds: Rect
)

object AccessibilityController {

    private const val MAX_TRAVERSAL_DEPTH = 24
    private const val MAX_TRAVERSAL_NODES = 650

    @Volatile
    private var lastIndexedElements: Map<Int, IndexedUiElement> = emptyMap()

    fun getIndexedElement(id: Int): IndexedUiElement? = lastIndexedElements[id]

    fun clearIndexedElements() {
        lastIndexedElements = emptyMap()
    }

    internal fun formatCompactElementLine(
        id: Int,
        className: String,
        text: String,
        contentDesc: String,
        viewId: String,
        clickable: Boolean,
        editable: Boolean,
        scrollable: Boolean,
        centerX: Int,
        centerY: Int
    ): String {
        val role = when {
            editable -> "input"
            "button" in className.lowercase() || "imagebutton" in className.lowercase() -> "btn"
            scrollable && text.isBlank() && contentDesc.isBlank() -> "scroll"
            clickable -> "tap"
            else -> "txt"
        }
        val rawLabel = when {
            text.isNotBlank() -> text.trim().replace('\n', ' ')
            contentDesc.isNotBlank() -> contentDesc.trim().replace('\n', ' ')
            viewId.isNotBlank() -> viewId.trim()
            else -> className.ifBlank { "view" }
        }.take(48)
        val flags = buildString {
            if (editable) append('E')
            if (clickable) append('C')
            if (scrollable) append('S')
        }
        val flagSuffix = if (flags.isNotEmpty()) " [$flags]" else ""
        return "[$id] $role \"$rawLabel\"$flagSuffix @$centerX,$centerY"
    }

    private fun readNonHintText(node: AccessibilityNodeInfo): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) return ""
        return node.text?.toString().orEmpty()
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun isServiceEnabledInSettings(context: Context): Boolean {
        val expected = ComponentName(context, ArchCodeAccessibilityService::class.java).flattenToString()
        val shortName = "${context.packageName}/.computeruse.ArchCodeAccessibilityService"
        val enabledServices = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull().orEmpty()
        val enabled = enabledServices.split(':').any {
            it.equals(expected, ignoreCase = true) || it.equals(shortName, ignoreCase = true)
        }
        ArchCodeAccessibilityService.updateEnabledInSettings(enabled)
        return enabled
    }

    fun refreshSystemPermissionState(context: Context): AccessibilityRuntimeState {
        isServiceEnabledInSettings(context)
        return ArchCodeAccessibilityService.runtimeState.value
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun requireServiceOrErrorJson(): Pair<ArchCodeAccessibilityService?, String?> {
        val svc = ArchCodeAccessibilityService.instance
        if (svc != null) return svc to null
        val err = JSONObject().apply {
            put("ok", false)
            put(
                "error",
                "Accessibility service 'ArchCode Computer Use' is not enabled yet. Ask the user to enable it in Control Hub -> Enable Accessibility."
            )
            put("requires_permission", "ACCESSIBILITY")
        }.toString(2)
        return null to err
    }

    suspend fun getHierarchy(maxDepth: Int = 10, includeInvisible: Boolean = false): String =
        withContext(Dispatchers.Default) {
            val (svc, err) = requireServiceOrErrorJson()
            if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

            val root = ImeKeyboardController.appRootNode(svc)
                ?: return@withContext JSONObject()
                    .put("ok", false)
                    .put("error", "No active window root available from AccessibilityService.")
                    .toString(2)

            val elements = JSONArray()
            val compactLines = mutableListOf<String>()
            val newIndex = HashMap<Int, IndexedUiElement>()
            val clampedDepth = maxDepth.coerceIn(2, 18)
            var counter = 1

            var visited = 0
            fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > clampedDepth || counter > 120 || visited >= MAX_TRAVERSAL_NODES) return
                visited++
                val visible = runCatching { node.isVisibleToUser }.getOrDefault(false)
                val text = runCatching { readNonHintText(node) }.getOrDefault("")
                val desc = runCatching { node.contentDescription?.toString().orEmpty() }.getOrDefault("")
                val viewId = runCatching { node.viewIdResourceName?.substringAfter(":id/").orEmpty() }.getOrDefault("")
                val cls = runCatching { node.className?.toString()?.substringAfterLast('.').orEmpty() }.getOrDefault("")
                val clickable = runCatching { isNodeClickable(node) }.getOrDefault(false)
                val isEditable = runCatching { node.isEditable }.getOrDefault(false)
                val isScrollable = runCatching { node.isScrollable }.getOrDefault(false)
                val isLongClickable = runCatching { node.isLongClickable }.getOrDefault(false)
                val actionable = clickable || isEditable || isScrollable || isLongClickable

                if ((visible || includeInvisible) &&
                    (text.isNotBlank() || desc.isNotBlank() || viewId.isNotBlank() || actionable)
                ) {
                    val bounds = Rect()
                    runCatching { node.getBoundsInScreen(bounds) }
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                        val elId = counter++
                        val label = text.ifBlank { desc }.ifBlank { viewId }
                        newIndex[elId] = IndexedUiElement(
                            id = elId,
                            label = label.take(80),
                            viewId = runCatching { node.viewIdResourceName.orEmpty() }.getOrDefault(""),
                            className = cls,
                            clickable = clickable,
                            editable = isEditable,
                            scrollable = isScrollable,
                            bounds = Rect(bounds)
                        )
                        compactLines.add(
                            formatCompactElementLine(
                                id = elId,
                                className = cls,
                                text = text,
                                contentDesc = desc,
                                viewId = viewId,
                                clickable = clickable,
                                editable = isEditable,
                                scrollable = isScrollable,
                                centerX = bounds.centerX(),
                                centerY = bounds.centerY()
                            )
                        )
                        elements.put(JSONObject().apply {
                            put("id", elId)
                            put("class", cls)
                            if (text.isNotBlank()) put("text", text.take(120))
                            if (desc.isNotBlank()) put("content_desc", desc.take(100))
                            if (viewId.isNotBlank()) put("view_id", viewId)
                            if (clickable) put("clickable", true)
                            if (isEditable) put("editable", true)
                            if (isScrollable) put("scrollable", true)
                            if (runCatching { node.isFocused }.getOrDefault(false)) put("focused", true)
                            put("x", bounds.centerX())
                            put("y", bounds.centerY())
                        })
                    }
                }
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                    traverse(child, depth + 1)
                }
            }

            traverse(root, 0)
            lastIndexedElements = newIndex.toMap()

            val (realW, realH) = svc.getRealDisplaySize()
            val imeWin = runCatching { ImeKeyboardController.findImeWindow(svc) }.getOrNull()
            val sendCandidates = runCatching { ImeKeyboardController.findSendButtonCandidates(root) }.getOrDefault(emptyList())
            JSONObject().apply {
                put("ok", true)
                put("package", runCatching { root.packageName?.toString().orEmpty() }.getOrDefault(""))
                put("screen_width", realW)
                put("screen_height", realH)
                put("ime_visible", imeWin != null)
                if (imeWin != null) {
                    put("ime_package", runCatching { imeWin.root?.packageName?.toString().orEmpty() }.getOrDefault(""))
                }
                put("send_button_count", sendCandidates.count { it.enabled })
                put("element_count", elements.length())
                put("tip", "Pass element_id (from [N] lines) to ui.tap, ui.long_press, ui.double_tap, or ui.type_text for fast accurate actions.")
                put("compact_tree", compactLines.joinToString("\n"))
                put("elements", elements)
            }.toString()
        }

    suspend fun findElement(query: String, matchBy: String = "any", index: Int = 0): String =
        withContext(Dispatchers.Default) {
            val (svc, err) = requireServiceOrErrorJson()
            if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
            val roots = collectSearchRoots(svc)
            if (roots.isEmpty()) {
                return@withContext JSONObject().put("ok", false).put("error", "No active window root available.").toString(2)
            }

            val needle = query.trim().lowercase()
            if (needle.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "'query' is required.").toString(2)
            }

            val matches = collectRankedMatchingNodes(roots, needle, matchBy)
            val arr = JSONArray()
            matches.take(25).forEachIndexed { idx, node ->
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                arr.put(JSONObject().apply {
                    put("match_index", idx)
                    put("class", node.className?.toString()?.substringAfterLast('.').orEmpty())
                    put("text", node.text?.toString().orEmpty())
                    put("content_desc", node.contentDescription?.toString().orEmpty())
                    put("view_id", node.viewIdResourceName.orEmpty())
                    put("clickable", isNodeClickable(node))
                    put("editable", node.isEditable)
                    put("center_x", bounds.centerX())
                    put("center_y", bounds.centerY())
                })
            }

            JSONObject().apply {
                put("ok", true)
                put("query", query)
                put("match_count", matches.size)
                put("selected_index", index.coerceIn(0, (matches.size - 1).coerceAtLeast(0)))
                put("matches", arr)
            }.toString(2)
        }

    suspend fun tap(
        x: Float = -1f,
        y: Float = -1f,
        text: String = "",
        viewId: String = "",
        elementId: Int = -1
    ): String =
        withContext(Dispatchers.Default) {
            val (svc, err) = requireServiceOrErrorJson()
            if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

            // Fast path: tap by numbered [element_id] returned by ui.get_hierarchy
            if (elementId > 0) {
                val cached = lastIndexedElements[elementId]
                if (cached == null) {
                    return@withContext JSONObject().apply {
                        put("ok", false)
                        put("error", "Unknown element_id [$elementId]. Call ui.get_hierarchy first to refresh numbered elements.")
                    }.toString(2)
                }
                val liveNode = collectSearchRoots(svc)
                    .firstNotNullOfOrNull { findNodeNearBounds(it, cached.bounds) }
                if (liveNode != null) {
                    val clickableNode = findClickableAncestor(liveNode) ?: liveNode
                    if (clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        return@withContext JSONObject().apply {
                            put("ok", true)
                            put("method", "element_id_action_click")
                            put("element_id", elementId)
                            put("target", cached.label)
                            put("x", cached.bounds.centerX())
                            put("y", cached.bounds.centerY())
                        }.toString(2)
                    }
                }
                val gest = svc.dispatchTapGestureDetailed(
                    cached.bounds.centerX().toFloat(),
                    cached.bounds.centerY().toFloat()
                )
                return@withContext JSONObject().apply {
                    put("ok", gest.ok)
                    put("method", "element_id_gesture_tap")
                    put("element_id", elementId)
                    put("target", cached.label)
                    put("x", cached.bounds.centerX())
                    put("y", cached.bounds.centerY())
                    if (!gest.ok) put("error", gest.reason)
                }.toString(2)
            }

            if (text.isNotBlank() || viewId.isNotBlank()) {
                val roots = collectSearchRoots(svc)
                val query = viewId.ifBlank { text }
                val by = if (viewId.isNotBlank()) "view_id" else "any"
                val node = collectRankedMatchingNodes(roots, query.trim().lowercase(), by).firstOrNull()
                if (node != null) {
                    val clickableNode = findClickableAncestor(node) ?: node
                    val clicked = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    val nodeBounds = Rect().apply { node.getBoundsInScreen(this) }
                    val clickableBounds = Rect().apply { clickableNode.getBoundsInScreen(this) }
                    val tapBounds = when {
                        !clickableBounds.isEmpty && clickableBounds.width() > 0 && clickableBounds.height() > 0 &&
                            (nodeBounds.isEmpty || nodeBounds.width() <= 0 || nodeBounds.height() <= 0) -> clickableBounds
                        !nodeBounds.isEmpty && nodeBounds.width() > 0 && nodeBounds.height() > 0 -> nodeBounds
                        else -> clickableBounds
                    }
                    if (clicked) {
                        return@withContext JSONObject().apply {
                            put("ok", true)
                            put("method", "accessibility_action_click")
                            put("target", query)
                            put("center_x", tapBounds.centerX())
                            put("center_y", tapBounds.centerY())
                        }.toString(2)
                    } else if (!tapBounds.isEmpty && tapBounds.width() > 0 && tapBounds.height() > 0) {
                        val gest = svc.dispatchTapGestureDetailed(
                            tapBounds.centerX().toFloat(),
                            tapBounds.centerY().toFloat()
                        )
                        return@withContext JSONObject().apply {
                            put("ok", gest.ok)
                            put("method", "gesture_tap_matched_bounds")
                            put("target", query)
                            put("x", tapBounds.centerX())
                            put("y", tapBounds.centerY())
                            if (!gest.ok) put("error", gest.reason)
                        }.toString(2)
                    }
                }
                if (x < 0f || y < 0f) {
                    return@withContext JSONObject().apply {
                        put("ok", false)
                        put("error", "UI element matching '$query' was not found on screen.")
                    }.toString(2)
                }
            }

            if (x < 0f || y < 0f) {
                return@withContext JSONObject().apply {
                    put("ok", false)
                    put("error", "Provide 'element_id', 'text'/'view_id', or positive (x, y) coordinates.")
                }.toString(2)
            }

            val gest = svc.dispatchTapGestureDetailed(x, y)
            JSONObject().apply {
                put("ok", gest.ok)
                put("method", "gesture_tap")
                put("x", x.toInt())
                put("y", y.toInt())
                if (!gest.ok) put("error", gest.reason)
            }.toString(2)
        }

    suspend fun longPress(
        x: Float = -1f,
        y: Float = -1f,
        text: String = "",
        viewId: String = "",
        durationMs: Long = 650L,
        elementId: Int = -1
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

        var targetX = x
        var targetY = y
        if (elementId > 0) {
            lastIndexedElements[elementId]?.let { cached ->
                targetX = cached.bounds.centerX().toFloat()
                targetY = cached.bounds.centerY().toFloat()
            }
        } else if (text.isNotBlank() || viewId.isNotBlank()) {
            val roots = collectSearchRoots(svc)
            val query = viewId.ifBlank { text }
            val by = if (viewId.isNotBlank()) "view_id" else "any"
            val node = if (roots.isNotEmpty()) collectRankedMatchingNodes(roots, query.trim().lowercase(), by).firstOrNull() else null
            if (node != null) {
                val clickable = findClickableAncestor(node) ?: node
                val bounds = Rect().apply { node.getBoundsInScreen(this) }
                val cBounds = Rect().apply { clickable.getBoundsInScreen(this) }
                val useBounds = if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) bounds else cBounds
                if (!useBounds.isEmpty) {
                    targetX = useBounds.centerX().toFloat()
                    targetY = useBounds.centerY().toFloat()
                }
            }
        }
        if (targetX < 0f || targetY < 0f) {
            return@withContext JSONObject().put("ok", false).put("error", "Target element or coordinates not found.").toString(2)
        }
        val gest = svc.dispatchTapGestureDetailed(targetX, targetY, durationMs.coerceIn(450L, 1500L))
        JSONObject().apply {
            put("ok", gest.ok)
            put("x", targetX.toInt())
            put("y", targetY.toInt())
            put("duration_ms", durationMs)
            if (!gest.ok) put("error", gest.reason)
        }.toString(2)
    }

    suspend fun typeText(
        text: String,
        targetHint: String = "",
        viewId: String = "",
        clearFirst: Boolean = true,
        submit: Boolean = false,
        humanLike: Boolean = false,
        elementId: Int = -1
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val root = ImeKeyboardController.appRootNode(svc)
            ?: return@withContext JSONObject().put("ok", false).put("error", "No active window root available.").toString(2)

        val targetNode = when {
            elementId > 0 -> lastIndexedElements[elementId]?.let { findNodeNearBounds(root, it.bounds) }
            viewId.isNotBlank() -> collectMatchingNodes(root, viewId.lowercase(), "view_id").firstOrNull()
            targetHint.isNotBlank() -> collectMatchingNodes(root, targetHint.lowercase(), "any")
                .firstOrNull { it.isEditable } ?: collectMatchingNodes(root, targetHint.lowercase(), "any").firstOrNull()
            else -> findFocusedOrFirstEditable(root)
        } ?: return@withContext JSONObject().apply {
            put("ok", false)
            put("error", "No editable input field found on screen. Tap the input field first or provide element_id/target_hint.")
        }.toString(2)

        if (!targetNode.isFocused) {
            targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        }

        val prefix = if (clearFirst) "" else readNonHintText(targetNode)
        val plan = HumanGestureMath.buildTypingPlan(prefix, text, humanLike = humanLike)
        var setOk = false
        for (step in plan) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, step.cumulativeText)
            }
            setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!setOk) break
            if (step.delayMs > 0L) delay(step.delayMs)
        }
        if (!setOk) {
            // Retry once after explicitly clicking to activate focus on stubborn WebView/custom inputs
            targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prefix + text)
            }
            setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }

        var submitOk = false
        var sendMethod = "none"
        var sendButtonFound = false
        var fieldCleared = false
        if (setOk && submit) {
            delay(35)
            val check = JSONObject(ImeKeyboardController.checkAndMaybeSend(autoTap = true))
            sendButtonFound = check.optBoolean("send_button_found", false)
            submitOk = check.optBoolean("sent", false)
            sendMethod = check.optString("send_method", "none")
            fieldCleared = check.optBoolean("verified_field_cleared", false)
        }

        JSONObject().apply {
            put("ok", setOk)
            put("typed_length", text.length)
            put("typing_steps", plan.size)
            put("human_like", humanLike)
            put("send_button_found", sendButtonFound)
            put("submitted", submitOk)
            if (submit) {
                put("send_method", sendMethod)
                put("verified_field_cleared", fieldCleared)
            }
            put("target_class", targetNode.className?.toString()?.substringAfterLast('.').orEmpty())
        }.toString(2)
    }

    suspend fun doubleTap(
        x: Float = -1f,
        y: Float = -1f,
        text: String = "",
        viewId: String = "",
        intervalMs: Long = 40L,
        elementId: Int = -1
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

        var targetX = x
        var targetY = y
        if (elementId > 0) {
            lastIndexedElements[elementId]?.let { cached ->
                targetX = cached.bounds.centerX().toFloat()
                targetY = cached.bounds.centerY().toFloat()
            }
        } else if (text.isNotBlank() || viewId.isNotBlank()) {
            val roots = collectSearchRoots(svc)
            val query = viewId.ifBlank { text }
            val by = if (viewId.isNotBlank()) "view_id" else "any"
            val node = if (roots.isNotEmpty()) collectRankedMatchingNodes(roots, query.trim().lowercase(), by).firstOrNull() else null
            if (node != null) {
                val bounds = Rect().apply { node.getBoundsInScreen(this) }
                if (!bounds.isEmpty) {
                    targetX = bounds.centerX().toFloat()
                    targetY = bounds.centerY().toFloat()
                }
            }
        }
        if (targetX < 0f || targetY < 0f) {
            return@withContext JSONObject().put("ok", false).put("error", "Target element or coordinates not found for double tap.").toString(2)
        }
        val ok = svc.dispatchDoubleTapGesture(targetX, targetY, intervalMs)
        JSONObject().apply {
            put("ok", ok)
            put("x", targetX.toInt())
            put("y", targetY.toInt())
            put("interval_ms", intervalMs)
            if (!ok && svc.lastGestureFailureReason.isNotBlank()) put("error", svc.lastGestureFailureReason)
        }.toString(2)
    }

    suspend fun dragAndDrop(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        holdMs: Long = 150L,
        moveMs: Long = 180L
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val ok = svc.dispatchDragGesture(startX, startY, endX, endY, holdMs, moveMs)
        JSONObject().apply {
            put("ok", ok)
            put("start_x", startX.toInt())
            put("start_y", startY.toInt())
            put("end_x", endX.toInt())
            put("end_y", endY.toInt())
            put("hold_ms", holdMs)
            put("move_ms", moveMs)
        }.toString(2)
    }

    suspend fun pinchZoom(
        direction: String = "in",
        centerX: Float = -1f,
        centerY: Float = -1f,
        distancePx: Float = 220f,
        durationMs: Long = 140L
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val dm = svc.resources.displayMetrics
        val cx = if (centerX > 0f) centerX else dm.widthPixels / 2f
        val cy = if (centerY > 0f) centerY else dm.heightPixels / 2f
        val zoomIn = direction.trim().lowercase() != "out"
        val ok = svc.dispatchPinchGesture(cx, cy, zoomIn = zoomIn, distancePx = distancePx, durationMs = durationMs)
        JSONObject().apply {
            put("ok", ok)
            put("direction", if (zoomIn) "in" else "out")
            put("center_x", cx.toInt())
            put("center_y", cy.toInt())
        }.toString(2)
    }

    suspend fun textAction(action: String): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val root = ImeKeyboardController.appRootNode(svc)
            ?: return@withContext JSONObject().put("ok", false).put("error", "No active window root available.").toString(2)
        val target = findFocusedOrFirstEditable(root)
            ?: return@withContext JSONObject().put("ok", false).put("error", "No focused or editable text field found.").toString(2)

        val norm = action.trim().lowercase()
        val ok = when (norm) {
            "copy" -> target.performAction(AccessibilityNodeInfo.ACTION_COPY)
            "paste" -> target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            "cut" -> target.performAction(AccessibilityNodeInfo.ACTION_CUT)
            "select_all" -> {
                val len = target.text?.length ?: 0
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                }
                target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
            }
            "clear" -> {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            }
            "enter", "submit" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                } else {
                    false
                }
            }
            else -> return@withContext JSONObject().put("ok", false).put("error", "Unsupported text action '$action'. Use copy, paste, cut, select_all, clear, or enter.").toString(2)
        }
        JSONObject().apply {
            put("ok", ok)
            put("action", norm)
        }.toString(2)
    }

    suspend fun scroll(direction: String = "down"): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val root = ImeKeyboardController.appRootNode(svc)
        val scrollable = root?.let { findScrollableNode(it) }
        val norm = direction.trim().lowercase()

        if (scrollable != null) {
            val action = when (norm) {
                "up", "left" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                else -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (scrollable.performAction(action)) {
                return@withContext JSONObject().apply {
                    put("ok", true)
                    put("method", "accessibility_scroll")
                    put("direction", norm)
                }.toString(2)
            }
        }

        val (realW, realH) = svc.getRealDisplaySize()
        val w = realW.toFloat()
        val h = realH.toFloat()
        val ok = when (norm) {
            "up" -> svc.dispatchSwipeGesture(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.78f, 110L, curved = false)
            "left" -> svc.dispatchSwipeGesture(w * 0.25f, h * 0.5f, w * 0.80f, h * 0.5f, 100L, curved = false)
            "right" -> svc.dispatchSwipeGesture(w * 0.80f, h * 0.5f, w * 0.25f, h * 0.5f, 100L, curved = false)
            else -> svc.dispatchSwipeGesture(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.30f, 110L, curved = false)
        }
        JSONObject().apply {
            put("ok", ok)
            put("method", "gesture_scroll")
            put("direction", norm)
        }.toString(2)
    }

    suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 110L,
        curved: Boolean = false
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val ok = svc.dispatchSwipeGesture(startX, startY, endX, endY, durationMs, curved = curved)
        JSONObject().apply {
            put("ok", ok)
            put("start_x", startX.toInt())
            put("start_y", startY.toInt())
            put("end_x", endX.toInt())
            put("end_y", endY.toInt())
            put("curved", curved)
        }.toString(2)
    }

    fun pressBack(): String = globalAction("back")

    fun pressHome(): String = globalAction("home")

    fun globalAction(action: String): String {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val norm = action.trim().lowercase()
        val code = when (norm) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "overview" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications", "notif_shade" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "split_screen" -> AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN
            "lock_screen" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            } else {
                return JSONObject().put("ok", false).put("error", "lock_screen requires Android 9+ (API 28).").toString(2)
            }
            else -> return JSONObject().put("ok", false).put("error", "Unsupported global action '$action'. Use back, home, recents, notifications, quick_settings, split_screen, or lock_screen.").toString(2)
        }
        val ok = svc.performGlobalAction(code)
        return JSONObject().put("ok", ok).put("action", norm).toString(2)
    }

    private fun collectSearchRoots(svc: ArchCodeAccessibilityService): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        ImeKeyboardController.appRootNode(svc)?.let { roots.add(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val wins = runCatching { svc.windows }.getOrNull().orEmpty()
            // Include other visible app windows (e.g., dialogs/popups) before falling back to IME keys.
            wins.filter { it.root != null && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .forEach { w ->
                    val r = w.root ?: return@forEach
                    if (roots.none { it == r }) roots.add(r)
                }
            wins.filter { it.root != null && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .forEach { w ->
                    val r = w.root ?: return@forEach
                    if (roots.none { it == r }) roots.add(r)
                }
        }
        return roots
    }

    private fun isNodeClickable(node: AccessibilityNodeInfo): Boolean =
        node.isClickable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK }

    internal fun scoreNodeMatch(
        text: String,
        contentDesc: String,
        viewId: String,
        className: String,
        isClickableOrHasClickableParent: Boolean,
        hasNonEmptyBounds: Boolean,
        needleLower: String,
        matchBy: String
    ): Int {
        val txt = text.trim().lowercase()
        val desc = contentDesc.trim().lowercase()
        val vid = viewId.trim().lowercase()
        val vidShort = vid.substringAfter(":id/")
        val cls = className.trim().lowercase()
        val exact = when (matchBy.lowercase()) {
            "text" -> txt == needleLower
            "content_desc" -> desc == needleLower
            "view_id" -> vid == needleLower || vidShort == needleLower
            "class" -> cls.substringAfterLast('.') == needleLower
            else -> txt == needleLower || desc == needleLower || vid == needleLower || vidShort == needleLower
        }
        val contains = when (matchBy.lowercase()) {
            "text" -> needleLower in txt
            "content_desc" -> needleLower in desc
            "view_id" -> needleLower in vid
            "class" -> needleLower in cls
            else -> needleLower in txt || needleLower in desc || needleLower in vid
        }
        if (!exact && !contains) return 0
        var score = if (exact) 100 else 40
        if (isClickableOrHasClickableParent) score += 35
        if (hasNonEmptyBounds) score += 20
        if ("button" in cls || "imagebutton" in cls) score += 10
        return score
    }

    private fun collectRankedMatchingNodes(
        roots: List<AccessibilityNodeInfo>,
        needleLower: String,
        matchBy: String
    ): List<AccessibilityNodeInfo> {
        val scored = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        roots.forEachIndexed { rootIndex, root ->
            val appBoost = if (rootIndex == 0) 15 else 0
            collectMatchingNodes(root, needleLower, matchBy).forEach { node ->
                val bounds = Rect().apply { node.getBoundsInScreen(this) }
                val clickable = isNodeClickable(node) || findClickableAncestor(node) != null
                val score = scoreNodeMatch(
                    text = node.text?.toString().orEmpty(),
                    contentDesc = node.contentDescription?.toString().orEmpty(),
                    viewId = node.viewIdResourceName.orEmpty(),
                    className = node.className?.toString().orEmpty(),
                    isClickableOrHasClickableParent = clickable,
                    hasNonEmptyBounds = !bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0,
                    needleLower = needleLower,
                    matchBy = matchBy
                ) + appBoost
                if (score > 0) scored.add(score to node)
            }
        }
        return scored.sortedByDescending { it.first }.map { it.second }
    }

    private fun collectMatchingNodes(
        root: AccessibilityNodeInfo,
        needleLower: String,
        matchBy: String
    ): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        var visited = 0
        fun dfs(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TRAVERSAL_DEPTH || visited >= MAX_TRAVERSAL_NODES) return
            visited++
            val txt = runCatching { node.text?.toString().orEmpty().lowercase() }.getOrDefault("")
            val desc = runCatching { node.contentDescription?.toString().orEmpty().lowercase() }.getOrDefault("")
            val vid = runCatching { node.viewIdResourceName.orEmpty().lowercase() }.getOrDefault("")
            val cls = runCatching { node.className?.toString().orEmpty().lowercase() }.getOrDefault("")
            val matched = when (matchBy.lowercase()) {
                "text" -> needleLower in txt
                "content_desc" -> needleLower in desc
                "view_id" -> needleLower in vid
                "class" -> needleLower in cls
                else -> needleLower in txt || needleLower in desc || needleLower in vid
            }
            if (matched && runCatching { node.isVisibleToUser }.getOrDefault(false)) {
                out.add(node)
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                dfs(child, depth + 1)
            }
        }
        dfs(root, 0)
        return out
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 12) {
            if (runCatching { isNodeClickable(cur) }.getOrDefault(false)) return cur
            cur = runCatching { cur.parent }.getOrNull()
            hops++
        }
        return null
    }

    private fun findNodeNearBounds(root: AccessibilityNodeInfo, target: Rect): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestDist = Int.MAX_VALUE
        var visited = 0
        fun dfs(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TRAVERSAL_DEPTH || visited >= MAX_TRAVERSAL_NODES) return
            visited++
            if (runCatching { node.isVisibleToUser }.getOrDefault(false)) {
                val b = Rect()
                runCatching { node.getBoundsInScreen(b) }
                if (!b.isEmpty) {
                    val dist = kotlin.math.abs(b.centerX() - target.centerX()) +
                        kotlin.math.abs(b.centerY() - target.centerY()) +
                        kotlin.math.abs(b.width() - target.width()) +
                        kotlin.math.abs(b.height() - target.height())
                    if (dist < bestDist && dist <= 48) {
                        bestDist = dist
                        best = node
                    }
                }
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                dfs(child, depth + 1)
            }
        }
        dfs(root, 0)
        return best
    }

    private fun findFocusedOrFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var focusedEditable: AccessibilityNodeInfo? = null
        var firstEditable: AccessibilityNodeInfo? = null
        var visited = 0
        fun dfs(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || focusedEditable != null || depth > MAX_TRAVERSAL_DEPTH || visited >= MAX_TRAVERSAL_NODES) return
            visited++
            val isEditable = runCatching { node.isEditable }.getOrDefault(false)
            val isVisible = runCatching { node.isVisibleToUser }.getOrDefault(false)
            if (isEditable && isVisible) {
                if (runCatching { node.isFocused }.getOrDefault(false)) {
                    focusedEditable = node
                    return
                }
                if (firstEditable == null) firstEditable = node
            }
            val count = runCatching { node.childCount }.getOrDefault(0)
            for (i in 0 until count) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                dfs(child, depth + 1)
                if (focusedEditable != null) return
            }
        }
        dfs(root, 0)
        return focusedEditable ?: firstEditable
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > MAX_TRAVERSAL_DEPTH) return null
        val isScroll = runCatching { root.isScrollable && root.isVisibleToUser }.getOrDefault(false)
        if (isScroll) return root
        val count = runCatching { root.childCount }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { root.getChild(i) }.getOrNull() ?: continue
            val found = findScrollableNode(child, depth + 1)
            if (found != null) return found
        }
        return null
    }
}
