package com.example.computeruse

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object AccessibilityController {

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
        context.startActivity(intent)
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
            if (svc == null) return@withContext err!!

            val root = svc.rootOrWindowRoot()
                ?: return@withContext JSONObject()
                    .put("ok", false)
                    .put("error", "No active window root available from AccessibilityService.")
                    .toString(2)

            val elements = JSONArray()
            val clampedDepth = maxDepth.coerceIn(2, 18)
            var counter = 0

            fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > clampedDepth || counter >= 140) return
                val visible = node.isVisibleToUser
                val text = node.text?.toString().orEmpty()
                val desc = node.contentDescription?.toString().orEmpty()
                val viewId = node.viewIdResourceName?.substringAfter(":id/").orEmpty()
                val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                val actionable = node.isClickable || node.isEditable || node.isScrollable || node.isLongClickable

                if ((visible || includeInvisible) &&
                    (text.isNotBlank() || desc.isNotBlank() || viewId.isNotBlank() || actionable)
                ) {
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                        elements.put(JSONObject().apply {
                            put("index", counter++)
                            put("depth", depth)
                            put("class", cls)
                            if (text.isNotBlank()) put("text", text.take(160))
                            if (desc.isNotBlank()) put("content_desc", desc.take(140))
                            if (viewId.isNotBlank()) put("view_id", viewId)
                            put("clickable", node.isClickable)
                            put("editable", node.isEditable)
                            put("scrollable", node.isScrollable)
                            put("focused", node.isFocused)
                            put("center_x", bounds.centerX())
                            put("center_y", bounds.centerY())
                            put(
                                "bounds",
                                JSONObject()
                                    .put("left", bounds.left)
                                    .put("top", bounds.top)
                                    .put("right", bounds.right)
                                    .put("bottom", bounds.bottom)
                            )
                        })
                    }
                }
                for (i in 0 until node.childCount) {
                    traverse(node.getChild(i), depth + 1)
                }
            }

            traverse(root, 0)

            JSONObject().apply {
                put("ok", true)
                put("package", root.packageName?.toString().orEmpty())
                put("element_count", elements.length())
                put("elements", elements)
            }.toString(2)
        }

    suspend fun findElement(query: String, matchBy: String = "any", index: Int = 0): String =
        withContext(Dispatchers.Default) {
            val (svc, err) = requireServiceOrErrorJson()
            if (svc == null) return@withContext err!!
            val root = svc.rootOrWindowRoot()
                ?: return@withContext JSONObject().put("ok", false).put("error", "No active window root available.").toString(2)

            val needle = query.trim().lowercase()
            if (needle.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "'query' is required.").toString(2)
            }

            val matches = collectMatchingNodes(root, needle, matchBy)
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
                    put("clickable", node.isClickable)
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

    suspend fun tap(x: Float = -1f, y: Float = -1f, text: String = "", viewId: String = ""): String =
        withContext(Dispatchers.Default) {
            val (svc, err) = requireServiceOrErrorJson()
            if (svc == null) return@withContext err!!

            val root = svc.rootOrWindowRoot()
            if (text.isNotBlank() || viewId.isNotBlank()) {
                val query = viewId.ifBlank { text }
                val by = if (viewId.isNotBlank()) "view_id" else "any"
                val node = root?.let { collectMatchingNodes(it, query.lowercase(), by).firstOrNull() }
                if (node != null) {
                    val clickableNode = findClickableAncestor(node) ?: node
                    val clicked = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    val bounds = Rect().apply { node.getBoundsInScreen(this) }
                    if (clicked) {
                        return@withContext JSONObject().apply {
                            put("ok", true)
                            put("method", "accessibility_action_click")
                            put("target", query)
                            put("center_x", bounds.centerX())
                            put("center_y", bounds.centerY())
                        }.toString(2)
                    } else if (!bounds.isEmpty) {
                        val gestOk = svc.dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                        return@withContext JSONObject().apply {
                            put("ok", gestOk)
                            put("method", "gesture_tap_matched_bounds")
                            put("target", query)
                            put("x", bounds.centerX())
                            put("y", bounds.centerY())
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
                    put("error", "Provide either 'text'/'view_id' or positive (x, y) coordinates.")
                }.toString(2)
            }

            val ok = svc.dispatchTapGesture(x, y)
            JSONObject().apply {
                put("ok", ok)
                put("method", "gesture_tap")
                put("x", x.toInt())
                put("y", y.toInt())
            }.toString(2)
        }

    suspend fun longPress(
        x: Float = -1f,
        y: Float = -1f,
        text: String = "",
        viewId: String = "",
        durationMs: Long = 650L
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err!!

        val root = svc.rootOrWindowRoot()
        var targetX = x
        var targetY = y
        if ((text.isNotBlank() || viewId.isNotBlank()) && root != null) {
            val query = viewId.ifBlank { text }
            val by = if (viewId.isNotBlank()) "view_id" else "any"
            val node = collectMatchingNodes(root, query.lowercase(), by).firstOrNull()
            if (node != null) {
                val bounds = Rect().apply { node.getBoundsInScreen(this) }
                targetX = bounds.centerX().toFloat()
                targetY = bounds.centerY().toFloat()
            }
        }
        if (targetX < 0f || targetY < 0f) {
            return@withContext JSONObject().put("ok", false).put("error", "Target element or coordinates not found.").toString(2)
        }
        val ok = svc.dispatchTapGesture(targetX, targetY, durationMs.coerceIn(450L, 1500L))
        JSONObject().apply {
            put("ok", ok)
            put("x", targetX.toInt())
            put("y", targetY.toInt())
            put("duration_ms", durationMs)
        }.toString(2)
    }

    suspend fun typeText(
        text: String,
        targetHint: String = "",
        viewId: String = "",
        clearFirst: Boolean = true,
        submit: Boolean = false
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err!!
        val root = svc.rootOrWindowRoot()
            ?: return@withContext JSONObject().put("ok", false).put("error", "No active window root available.").toString(2)

        val targetNode = when {
            viewId.isNotBlank() -> collectMatchingNodes(root, viewId.lowercase(), "view_id").firstOrNull()
            targetHint.isNotBlank() -> collectMatchingNodes(root, targetHint.lowercase(), "any")
                .firstOrNull { it.isEditable } ?: collectMatchingNodes(root, targetHint.lowercase(), "any").firstOrNull()
            else -> findFocusedOrFirstEditable(root)
        } ?: return@withContext JSONObject().apply {
            put("ok", false)
            put("error", "No editable input field found on screen. Tap the input field first or provide target_hint.")
        }.toString(2)

        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        delay(80)

        val newValue = if (clearFirst) {
            text
        } else {
            val existing = targetNode.text?.toString().orEmpty()
            existing + text
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newValue)
        }
        val setOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

        var submitOk = false
        if (setOk && submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            delay(80)
            submitOk = targetNode.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        JSONObject().apply {
            put("ok", setOk)
            put("typed_length", text.length)
            put("submitted", submitOk)
            put("target_class", targetNode.className?.toString()?.substringAfterLast('.').orEmpty())
        }.toString(2)
    }

    suspend fun scroll(direction: String = "down"): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err!!
        val root = svc.rootOrWindowRoot()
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

        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val ok = when (norm) {
            "up" -> svc.dispatchSwipeGesture(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.78f, 340L)
            "left" -> svc.dispatchSwipeGesture(w * 0.25f, h * 0.5f, w * 0.80f, h * 0.5f, 320L)
            "right" -> svc.dispatchSwipeGesture(w * 0.80f, h * 0.5f, w * 0.25f, h * 0.5f, 320L)
            else -> svc.dispatchSwipeGesture(w * 0.5f, h * 0.78f, w * 0.5f, h * 0.30f, 340L)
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
        durationMs: Long = 350L
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err!!
        val ok = svc.dispatchSwipeGesture(startX, startY, endX, endY, durationMs)
        JSONObject().apply {
            put("ok", ok)
            put("start_x", startX.toInt())
            put("start_y", startY.toInt())
            put("end_x", endX.toInt())
            put("end_y", endY.toInt())
        }.toString(2)
    }

    fun pressBack(): String {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return err!!
        val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        return JSONObject().put("ok", ok).put("action", "back").toString(2)
    }

    fun pressHome(): String {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return err!!
        val ok = svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return JSONObject().put("ok", ok).put("action", "home").toString(2)
    }

    private fun collectMatchingNodes(
        root: AccessibilityNodeInfo,
        needleLower: String,
        matchBy: String
    ): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val txt = node.text?.toString().orEmpty().lowercase()
            val desc = node.contentDescription?.toString().orEmpty().lowercase()
            val vid = node.viewIdResourceName.orEmpty().lowercase()
            val cls = node.className?.toString().orEmpty().lowercase()
            val matched = when (matchBy.lowercase()) {
                "text" -> needleLower in txt
                "content_desc" -> needleLower in desc
                "view_id" -> needleLower in vid
                "class" -> needleLower in cls
                else -> needleLower in txt || needleLower in desc || needleLower in vid
            }
            if (matched && node.isVisibleToUser) {
                out.add(node)
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return out
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable) return cur
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun findFocusedOrFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var firstEditable: AccessibilityNodeInfo? = null
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isEditable && node.isVisibleToUser) {
                if (node.isFocused) {
                    firstEditable = node
                    return
                }
                if (firstEditable == null) firstEditable = node
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return firstEditable
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (root.isScrollable && root.isVisibleToUser) return root
        for (i in 0 until root.childCount) {
            val found = findScrollableNode(root.getChild(i) ?: continue)
            if (found != null) return found
        }
        return null
    }
}
