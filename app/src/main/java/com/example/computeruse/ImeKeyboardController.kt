package com.example.computeruse

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class KeyboardLayer {
    LOWER,
    UPPER,
    SYMBOLS,
    MORE_SYMBOLS
}

data class SendButtonCandidate(
    val score: Int,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val className: String,
    val enabled: Boolean,
    val bounds: Rect
)

object ImeKeyboardMath {

    private val KNOWN_IME_PACKAGE_HINTS = listOf(
        "inputmethod",
        "gboard",
        "keyboard",
        "swiftkey",
        "honeyboard",
        "touchpal",
        "fleksy",
        "latinime",
        "openboard",
        "florisboard",
        "heliboard"
    )

    private val EXTENDED_SYMBOLS: Set<Char> = setOf(
        '~', '`', '|', '•', '√', 'π', '÷', '×', '¶', '∆',
        '£', '¢', '€', '¥', '^', '°', '=', '{', '}', '\\',
        '%', '©', '®', '™', '✓', '[', ']'
    )

    private val IME_ACTION_SEND_KEYWORDS = setOf(
        "send", "search", "go", "done", "submit", "next", "enter", "return", "arrow", "action"
    )

    private val SEND_FALSE_POSITIVES = listOf(
        "resend", "send money", "send later", "send gift", "send feedback",
        "send diagnostic", "send crash", "unsent", "sent"
    )

    fun isImePackage(pkg: String): Boolean {
        val lower = pkg.trim().lowercase()
        if (lower.isEmpty()) return false
        return KNOWN_IME_PACKAGE_HINTS.any { it in lower }
    }

    fun classifyKeyboardLayer(ch: Char): KeyboardLayer = when {
        ch in 'A'..'Z' -> KeyboardLayer.UPPER
        ch in 'a'..'z' || ch == ' ' || ch == '\n' -> KeyboardLayer.LOWER
        ch in EXTENDED_SYMBOLS -> KeyboardLayer.MORE_SYMBOLS
        else -> KeyboardLayer.SYMBOLS
    }

    fun resolveKeyLabelCandidates(ch: Char): List<String> = when (ch) {
        ' ' -> listOf("space", "spacebar", "space key", " ")
        '\n' -> listOf("send", "enter", "return", "done", "search", "go", "next")
        '.' -> listOf(".", "period", "full stop", "dot")
        ',' -> listOf(",", "comma")
        '?' -> listOf("?", "question mark")
        '!' -> listOf("!", "exclamation mark", "exclamation point")
        '@' -> listOf("@", "at", "at sign")
        '#' -> listOf("#", "hash", "pound", "number sign")
        '$' -> listOf("$", "dollar", "dollar sign")
        '%' -> listOf("%", "percent", "percent sign")
        '&' -> listOf("&", "ampersand")
        '-' -> listOf("-", "dash", "hyphen", "minus")
        '_' -> listOf("_", "underscore")
        '+' -> listOf("+", "plus")
        '=' -> listOf("=", "equals")
        '/' -> listOf("/", "slash", "forward slash")
        '\\' -> listOf("\\", "backslash")
        ':' -> listOf(":", "colon")
        ';' -> listOf(";", "semicolon")
        '\'' -> listOf("'", "apostrophe", "single quote")
        '"' -> listOf("\"", "quotation mark", "double quote", "quote")
        '(' -> listOf("(", "left parenthesis", "open parenthesis")
        ')' -> listOf(")", "right parenthesis", "close parenthesis")
        '*' -> listOf("*", "asterisk", "star")
        else -> listOf(ch.toString())
    }

    fun resolveSpecialKeyLabels(keyName: String): List<String> {
        return when (keyName.trim().lowercase()) {
            "space", "spacebar" -> listOf("space", "spacebar", "space key")
            "backspace", "delete", "del" -> listOf("delete", "backspace")
            "shift", "caps", "uppercase" -> listOf("shift", "capital", "caps lock", "shift on", "shift off")
            "symbols", "numbers", "?123", "123" -> listOf("symbol keyboard", "symbols", "?123", "123")
            "more_symbols", "=\\<" -> listOf("more symbols", "=\\<", "~`|")
            "letters", "abc" -> listOf("letter keyboard", "letters", "abc")
            "send" -> listOf("send", "send message")
            "search" -> listOf("search")
            "go" -> listOf("go")
            "done" -> listOf("done")
            "next" -> listOf("next")
            "enter", "return" -> listOf("enter", "return", "newline", "done", "go", "search", "send")
            else -> listOf(keyName.trim().lowercase())
        }
    }

    fun isKeyboardActionSendLabel(rawLabel: String): Boolean {
        val label = rawLabel.trim().lowercase()
        if (label.isEmpty()) return false
        if (SEND_FALSE_POSITIVES.any { it in label }) return false
        return IME_ACTION_SEND_KEYWORDS.any { kw ->
            label == kw || label.startsWith("$kw ") || label.endsWith(" $kw") || "$kw key" in label
        }
    }

    /**
     * Scores an app UI node to determine if it is a real composer Send/Submit/Post button.
     * Returns 0 if the node is unlikely to be a Send button.
     */
    fun scoreSendButtonCandidate(
        text: String,
        contentDesc: String,
        viewId: String,
        className: String,
        isEditable: Boolean,
        isClickable: Boolean
    ): Int {
        if (isEditable) return 0
        val txt = text.trim().lowercase()
        val desc = contentDesc.trim().lowercase()
        val vid = viewId.substringAfter(":id/").trim().lowercase()
        val combined = "$txt $desc".trim()

        if (combined.isNotEmpty() && SEND_FALSE_POSITIVES.any { it in combined }) {
            return 0
        }

        var score = 0
        when {
            desc == "send" || txt == "send" -> score += 100
            desc == "send message" || txt == "send message" -> score += 98
            desc == "submit" || txt == "submit" -> score += 92
            desc == "post" || txt == "post" || desc == "reply" || txt == "reply" -> score += 84
            desc == "send comment" || desc == "send dm" || desc == "send chat" -> score += 95
            desc.startsWith("send ") || txt.startsWith("send ") -> score += 62
            "send" in desc && desc.length <= 24 -> score += 55
            "send" in txt && txt.length <= 20 -> score += 52
            desc == "search" || txt == "search" -> score += 60
            desc == "go" || txt == "go" -> score += 50
            desc == "comment" || txt == "comment" -> score += 58
        }

        if (vid.isNotEmpty()) {
            when {
                vid in setOf("send", "send_button", "btn_send", "ib_send", "composer_send", "chat_send", "send_btn", "send_message_button", "button_send") ->
                    score += 90
                "send" in vid && "resend" !in vid && "sender" !in vid && "msg" !in vid ->
                    score += 65
                "send" in vid && "sender" !in vid && "resend" !in vid ->
                    score += 48
                vid in setOf("submit", "submit_btn", "btn_submit", "post_button") ->
                    score += 70
            }
        }

        if (score == 0) return 0

        if (isClickable) score += 20
        val clsLower = className.lowercase()
        if ("button" in clsLower || "imageview" in clsLower || "imagebutton" in clsLower) {
            score += 12
        }
        return score
    }
}

object ImeKeyboardController {

    private fun requireServiceOrErrorJson(): Pair<ArchCodeAccessibilityService?, String?> {
        val svc = ArchCodeAccessibilityService.instance
        if (svc != null) return svc to null
        val err = JSONObject().apply {
            put("ok", false)
            put(
                "error",
                "Accessibility service 'ArchCode Computer Use' is not enabled. Enable it in Control Hub -> Enable Accessibility."
            )
            put("requires_permission", "ACCESSIBILITY")
        }.toString(2)
        return null to err
    }

    fun findImeWindow(svc: ArchCodeAccessibilityService): AccessibilityWindowInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        val wins = runCatching { svc.windows }.getOrNull().orEmpty()
        return wins.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.root != null }
            ?: wins.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?: wins.firstOrNull { w ->
                val pkg = w.root?.packageName?.toString().orEmpty()
                ImeKeyboardMath.isImePackage(pkg)
            }
    }

    fun findAppWindow(svc: ArchCodeAccessibilityService): AccessibilityWindowInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        val wins = runCatching { svc.windows }.getOrNull().orEmpty()
        return wins.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused && it.root != null }
            ?: wins.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.root != null }
            ?: wins.firstOrNull { w ->
                w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.root != null &&
                    !ImeKeyboardMath.isImePackage(w.root?.packageName?.toString().orEmpty())
            }
    }

    fun isImeVisible(svc: ArchCodeAccessibilityService): Boolean = findImeWindow(svc) != null

    fun appRootNode(svc: ArchCodeAccessibilityService): AccessibilityNodeInfo? {
        findAppWindow(svc)?.root?.let { return it }
        val active = svc.rootOrWindowRoot()
        if (active != null && !ImeKeyboardMath.isImePackage(active.packageName?.toString().orEmpty())) {
            return active
        }
        return active
    }

    suspend fun getKeyboardState(): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

        val imeWin = findImeWindow(svc)
        val appRoot = appRootNode(svc)
        val imeBounds = Rect()
        imeWin?.getBoundsInScreen(imeBounds)
        val imeRoot = imeWin?.root
        val imePkg = imeRoot?.packageName?.toString().orEmpty()

        val keyNodes = imeRoot?.let { collectImeKeyNodes(it) }.orEmpty()
        val actionKey = imeRoot?.let { findImeActionKey(it, imeBounds) }
        val sendCandidates = appRoot?.let { findSendButtonCandidates(it) }.orEmpty()

        val sampleKeys = JSONArray()
        keyNodes.take(30).forEach { n ->
            val label = n.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                ?: n.text?.toString().orEmpty()
            if (label.isNotBlank()) sampleKeys.put(label.take(24))
        }

        val sendArr = JSONArray()
        sendCandidates.take(5).forEach { c ->
            sendArr.put(candidateToJson(c))
        }

        JSONObject().apply {
            put("ok", true)
            put("ime_visible", imeWin != null)
            put("ime_package", imePkg)
            put("is_gboard", "google.android.inputmethod" in imePkg.lowercase() || "gboard" in imePkg.lowercase())
            if (imeWin != null && !imeBounds.isEmpty) {
                put("ime_bounds", rectToJson(imeBounds))
            }
            put("exposed_key_count", keyNodes.size)
            put("has_send_action_key", actionKey != null)
            if (actionKey != null) {
                val b = Rect().apply { actionKey.getBoundsInScreen(this) }
                put("action_key_label", nodeDisplayLabel(actionKey))
                put("action_key_center_x", b.centerX())
                put("action_key_center_y", b.centerY())
            }
            put("sample_keys", sampleKeys)
            put("app_package", appRoot?.packageName?.toString().orEmpty())
            put("app_send_buttons", sendArr)
        }.toString(2)
    }

    suspend fun tapKey(keyLabel: String): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""
        val imeWin = findImeWindow(svc)
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("error", "No pop-up keyboard (Gboard/IME) is currently visible on screen. Tap an input field first.")
                .toString(2)

        val imeRoot = imeWin.root
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("error", "Keyboard window is open, but its accessibility tree is empty.")
                .toString(2)

        val imeBounds = Rect().apply { imeWin.getBoundsInScreen(this) }
        val norm = keyLabel.trim().lowercase()
        val node = if (norm in setOf("send", "enter", "return", "go", "search", "done", "next")) {
            findImeActionKey(imeRoot, imeBounds)
                ?: findImeKeyNode(imeRoot, ImeKeyboardMath.resolveSpecialKeyLabels(norm))
        } else {
            findImeKeyNode(imeRoot, ImeKeyboardMath.resolveSpecialKeyLabels(norm))
        }

        if (node == null) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "Key '$keyLabel' was not found on the active keyboard.")
                .put("ime_package", imeRoot.packageName?.toString().orEmpty())
                .toString(2)
        }

        val tapped = tapNodePhysically(svc, node)
        val b = Rect().apply { node.getBoundsInScreen(this) }
        JSONObject().apply {
            put("ok", tapped)
            put("key", nodeDisplayLabel(node).ifBlank { keyLabel })
            put("ime_package", imeRoot.packageName?.toString().orEmpty())
            put("x", b.centerX())
            put("y", b.centerY())
        }.toString(2)
    }

    suspend fun checkAndMaybeSend(
        autoTap: Boolean,
        customQuery: String = ""
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

        val appRoot = appRootNode(svc)
        val imeWin = findImeWindow(svc)
        val imeBounds = Rect().also { r -> imeWin?.getBoundsInScreen(r) }
        val imeActionNode = imeWin?.root?.let { findImeActionKey(it, imeBounds) }
        val editableBefore = appRoot?.let { findFocusedOrFirstEditable(it) }
        val textBefore = editableBefore?.text?.toString().orEmpty()

        val candidates = appRoot?.let { findSendButtonCandidates(it, customQuery) }.orEmpty()
        val bestAppCandidate = candidates.firstOrNull { it.enabled && it.score >= 45 }

        val sendArr = JSONArray()
        candidates.take(6).forEach { sendArr.put(candidateToJson(it)) }

        if (!autoTap) {
            return@withContext JSONObject().apply {
                put("ok", true)
                put("checked", true)
                put("sent", false)
                put("ime_visible", imeWin != null)
                put("ime_action_available", imeActionNode != null)
                if (imeActionNode != null) put("ime_action_label", nodeDisplayLabel(imeActionNode))
                put("send_button_found", bestAppCandidate != null || imeActionNode != null)
                put("send_candidates", sendArr)
                put("current_input_length", textBefore.length)
            }.toString(2)
        }

        // Perform real-time send click: prefer enabled app composer Send button -> Gboard action key -> ACTION_IME_ENTER
        var sent = false
        var sendMethod = "none"
        var tappedLabel = ""

        if (bestAppCandidate != null && appRoot != null) {
            val refreshedNode = findNodeMatchingBounds(appRoot, bestAppCandidate.bounds)
            if (refreshedNode != null) {
                sent = tapNodePhysically(svc, refreshedNode)
                if (sent) {
                    sendMethod = "app_send_button"
                    tappedLabel = bestAppCandidate.contentDesc.ifBlank { bestAppCandidate.text.ifBlank { bestAppCandidate.viewId } }
                }
            } else {
                sent = svc.dispatchTapGesture(bestAppCandidate.bounds.centerX().toFloat(), bestAppCandidate.bounds.centerY().toFloat(), 55L)
                if (sent) {
                    sendMethod = "app_send_bounds_tap"
                    tappedLabel = bestAppCandidate.contentDesc.ifBlank { bestAppCandidate.text }
                }
            }
        }

        if (!sent && imeActionNode != null) {
            sent = tapNodePhysically(svc, imeActionNode)
            if (sent) {
                sendMethod = "gboard_action_key"
                tappedLabel = nodeDisplayLabel(imeActionNode)
            }
        }

        if (!sent && editableBefore != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            sent = runCatching {
                editableBefore.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
            if (sent) sendMethod = "ime_enter_action"
        }

        var fieldCleared = false
        var postLen = textBefore.length
        if (sent) {
            delay(60)
            val afterRoot = appRootNode(svc)
            val editableAfter = afterRoot?.let { findFocusedOrFirstEditable(it) }
            val textAfter = editableAfter?.text?.toString().orEmpty()
            postLen = textAfter.length
            fieldCleared = textBefore.isNotBlank() && (textAfter.isBlank() || textAfter != textBefore)
        }

        JSONObject().apply {
            put("ok", sent)
            put("sent", sent)
            put("send_method", sendMethod)
            if (tappedLabel.isNotBlank()) put("send_target", tappedLabel)
            put("verified_field_cleared", fieldCleared)
            put("pre_send_text_length", textBefore.length)
            put("post_send_text_length", postLen)
            put("ime_visible", imeWin != null)
            put("ime_action_available", imeActionNode != null)
            put("send_candidates", sendArr)
            if (!sent) {
                put("error", "No enabled Send button or keyboard action key was found on screen.")
            }
        }.toString(2)
    }

    suspend fun typeViaGboard(
        text: String,
        targetHint: String = "",
        viewId: String = "",
        clearFirst: Boolean = true,
        autoSend: Boolean = false,
        humanLike: Boolean = false,
        maxGboardKeyChars: Int = 140
    ): String = withContext(Dispatchers.Default) {
        val (svc, err) = requireServiceOrErrorJson()
        if (svc == null) return@withContext err ?: """{"ok":false,"error":"Accessibility service is not bound."}"""

        val appRoot = appRootNode(svc)
            ?: return@withContext JSONObject().put("ok", false).put("error", "No active app window found.").toString(2)

        val targetNode = when {
            viewId.isNotBlank() -> collectMatchingNodes(appRoot, viewId.lowercase(), "view_id").firstOrNull()
            targetHint.isNotBlank() -> collectMatchingNodes(appRoot, targetHint.lowercase(), "any")
                .firstOrNull { it.isEditable } ?: collectMatchingNodes(appRoot, targetHint.lowercase(), "any").firstOrNull()
            else -> findFocusedOrFirstEditable(appRoot)
        } ?: return@withContext JSONObject().apply {
            put("ok", false)
            put("error", "No editable input field found in the active app. Tap the message/search box first or pass target_hint.")
        }.toString(2)

        // Instant fast path: atomic ACTION_SET_TEXT with real verification (falls back to IME taps if silently ignored)
        if (!humanLike && !targetNode.isPassword) {
            if (!runCatching { targetNode.isFocused }.getOrDefault(false)) {
                runCatching { targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            }
            val existing = if (clearFirst) {
                ""
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && runCatching { targetNode.isShowingHintText }.getOrDefault(false)) {
                ""
            } else {
                runCatching { targetNode.text?.toString().orEmpty() }.getOrDefault("")
            }
            val desired = existing + text
            val setArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, desired)
            }
            val performed = runCatching { targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs) }.getOrDefault(false)
            if (performed) {
                runCatching { targetNode.refresh() }
                val landed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && runCatching { targetNode.isShowingHintText }.getOrDefault(false)) {
                    ""
                } else {
                    runCatching { targetNode.text?.toString().orEmpty() }.getOrDefault("")
                }
                val expectedNoNewline = desired.replace("\n", "")
                val verified = desired.isEmpty() || landed == desired || landed.replace("\n", "") == expectedNoNewline
                if (verified) {
                    val sendCheckJson = if (autoSend) {
                        delay(35)
                        JSONObject(checkAndMaybeSend(autoTap = true))
                    } else {
                        JSONObject()
                    }
                    return@withContext JSONObject().apply {
                        put("ok", true)
                        put("typing_method", "instant_action_set_text")
                        put("gboard_keys_tapped", 0)
                        put("typed_length", text.length)
                        put("verified_exact", true)
                        put("actual_text_preview", landed.take(120))
                        put("send_button_found", sendCheckJson.optBoolean("send_button_found", false))
                        put("ime_action_available", sendCheckJson.optBoolean("ime_action_available", false))
                        put("sent", sendCheckJson.optBoolean("sent", false))
                        if (sendCheckJson.has("send_method")) put("send_method", sendCheckJson.optString("send_method"))
                        if (sendCheckJson.has("send_target")) put("send_target", sendCheckJson.optString("send_target"))
                        put("verified_field_cleared", sendCheckJson.optBoolean("verified_field_cleared", false))
                    }.toString()
                }
            }
        }

        // Step 1: Focus input field physically to pop up Gboard in real time
        val targetBounds = Rect().apply { targetNode.getBoundsInScreen(this) }
        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!targetBounds.isEmpty) {
            svc.dispatchTapGesture(targetBounds.centerX().toFloat(), targetBounds.centerY().toFloat(), 12L)
        }

        // Wait up to 600ms (25ms poll) for pop-up Gboard / IME window
        var imeWin = findImeWindow(svc)
        var waitedMs = 0
        while (imeWin == null && waitedMs < 600) {
            delay(25)
            waitedMs += 25
            if (waitedMs == 250 && !targetBounds.isEmpty) {
                svc.dispatchTapGesture(targetBounds.centerX().toFloat(), targetBounds.centerY().toFloat(), 12L)
            }
            imeWin = findImeWindow(svc)
        }

        if (clearFirst) {
            val clearArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
            delay(15)
        }

        val imePkg = imeWin?.root?.packageName?.toString().orEmpty()
        var tappedKeys = 0
        var method = "action_set_text_no_ime"
        var currentLayer = KeyboardLayer.LOWER
        var usedFallbackForRest = false

        val imeRootForCheck = imeWin?.root
        val canTapKeys = imeRootForCheck != null &&
            text.length <= maxGboardKeyChars &&
            runCatching { collectImeKeyNodes(imeRootForCheck).size >= 10 }.getOrDefault(false)

        if (canTapKeys) {
            method = "ime_node_tap"
            for (idx in text.indices) {
                if (SafetyPolicyManager.isStopRequested()) break
                val ch = text[idx]
                val desiredLayer = ImeKeyboardMath.classifyKeyboardLayer(ch)

                val rootNow = findImeWindow(svc)?.root
                if (rootNow == null) {
                    usedFallbackForRest = true
                    break
                }

                // Switch keyboard layer if required (lowercase / uppercase / symbols / more symbols)
                if (ch != ' ' && ch != '\n' && desiredLayer != currentLayer) {
                    when (desiredLayer) {
                        KeyboardLayer.LOWER -> {
                            if (currentLayer == KeyboardLayer.SYMBOLS || currentLayer == KeyboardLayer.MORE_SYMBOLS) {
                                tapSpecialLayerKey(svc, rootNow, "letters")
                                currentLayer = KeyboardLayer.LOWER
                            } else if (currentLayer == KeyboardLayer.UPPER) {
                                tapSpecialLayerKey(svc, rootNow, "shift")
                                currentLayer = KeyboardLayer.LOWER
                            }
                        }
                        KeyboardLayer.UPPER -> {
                            if (currentLayer == KeyboardLayer.SYMBOLS || currentLayer == KeyboardLayer.MORE_SYMBOLS) {
                                tapSpecialLayerKey(svc, rootNow, "letters")
                                delay(25)
                            }
                            findImeWindow(svc)?.root?.let { r2 ->
                                tapSpecialLayerKey(svc, r2, "shift")
                                currentLayer = KeyboardLayer.UPPER
                            }
                        }
                        KeyboardLayer.SYMBOLS -> {
                            if (currentLayer == KeyboardLayer.MORE_SYMBOLS) {
                                tapSpecialLayerKey(svc, rootNow, "symbols")
                            } else {
                                tapSpecialLayerKey(svc, rootNow, "symbols")
                            }
                            currentLayer = KeyboardLayer.SYMBOLS
                        }
                        KeyboardLayer.MORE_SYMBOLS -> {
                            if (currentLayer == KeyboardLayer.LOWER || currentLayer == KeyboardLayer.UPPER) {
                                tapSpecialLayerKey(svc, rootNow, "symbols")
                                delay(25)
                            }
                            findImeWindow(svc)?.root?.let { r2 ->
                                tapSpecialLayerKey(svc, r2, "more_symbols")
                            }
                            currentLayer = KeyboardLayer.MORE_SYMBOLS
                        }
                    }
                    delay(25)
                }

                val activeImeRoot = findImeWindow(svc)?.root
                val candidates = ImeKeyboardMath.resolveKeyLabelCandidates(ch)
                val keyNode = activeImeRoot?.let {
                    if (ch == '\n') {
                        val b = Rect().also { r -> findImeWindow(svc)?.getBoundsInScreen(r) }
                        findImeActionKey(it, b) ?: findImeKeyNode(it, candidates)
                    } else {
                        findImeKeyNode(it, candidates)
                    }
                }

                if (keyNode != null && tapNodePhysically(svc, keyNode, durationMs = 12L)) {
                    tappedKeys++
                    // Gboard auto-unshifts after one uppercase letter
                    if (currentLayer == KeyboardLayer.UPPER) currentLayer = KeyboardLayer.LOWER
                    if (humanLike) {
                        val pause = when (ch) {
                            '.', ',', '!', '?', '\n' -> 12L
                            ' ' -> 8L
                            else -> 4L + (idx % 3L)
                        }
                        delay(pause)
                    } else {
                        delay(2L)
                    }
                } else {
                    usedFallbackForRest = true
                    break
                }
            }
        } else {
            usedFallbackForRest = true
        }

        // Verify exact landed text in the app's composer; complete/repair cleanly if needed
        delay(20)
        val freshAppRoot = appRootNode(svc)
        val freshTarget = freshAppRoot?.let {
            when {
                viewId.isNotBlank() -> collectMatchingNodes(it, viewId.lowercase(), "view_id").firstOrNull()
                targetHint.isNotBlank() -> collectMatchingNodes(it, targetHint.lowercase(), "any").firstOrNull { n -> n.isEditable }
                else -> findFocusedOrFirstEditable(it)
            }
        } ?: targetNode

        val expectedText = text.replace("\n", "")
        var actualText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && freshTarget.isShowingHintText) {
            ""
        } else {
            freshTarget.text?.toString().orEmpty()
        }
        var verifiedExact = !clearFirst || actualText == text || actualText.replace("\n", "") == expectedText

        if (usedFallbackForRest || (!verifiedExact && clearFirst && text.isNotEmpty() && !freshTarget.isPassword)) {
            val fallbackText = if (clearFirst) text else actualText + text.drop(tappedKeys)
            val fallbackPlan = HumanGestureMath.buildTypingPlan("", fallbackText, humanLike = false)
            var okFallback = false
            for (step in fallbackPlan) {
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, step.cumulativeText)
                }
                okFallback = freshTarget.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!okFallback) break
                if (step.delayMs > 0L) delay(step.delayMs)
            }
            if (okFallback) {
                method = when {
                    tappedKeys > 0 -> "ime_node_tap_plus_set_text"
                    imeWin != null -> "action_set_text_ime_open"
                    else -> "action_set_text_no_ime"
                }
            }
            delay(15)
            actualText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && freshTarget.isShowingHintText) {
                ""
            } else {
                freshTarget.text?.toString().orEmpty()
            }
            verifiedExact = actualText == text || actualText.replace("\n", "") == expectedText
        }

        // Step 2: Check Send button & Gboard IME action key only when requested
        val sendCheckJson = if (autoSend) {
            delay(30)
            JSONObject(checkAndMaybeSend(autoTap = true))
        } else {
            JSONObject()
        }

        JSONObject().apply {
            put("ok", verifiedExact || tappedKeys > 0 || sendCheckJson.optBoolean("sent", false))
            put("ime_visible", imeWin != null)
            put("ime_package", imePkg)
            put("typing_method", method)
            put("gboard_keys_tapped", tappedKeys)
            put("typed_length", text.length)
            put("verified_exact", verifiedExact)
            if (!freshTarget.isPassword) put("actual_text_preview", actualText.take(120))
            put("send_button_found", sendCheckJson.optBoolean("send_button_found", false))
            put("ime_action_available", sendCheckJson.optBoolean("ime_action_available", false))
            if (sendCheckJson.has("ime_action_label")) put("ime_action_label", sendCheckJson.optString("ime_action_label"))
            put("sent", sendCheckJson.optBoolean("sent", false))
            if (sendCheckJson.has("send_method")) put("send_method", sendCheckJson.optString("send_method"))
            if (sendCheckJson.has("send_target")) put("send_target", sendCheckJson.optString("send_target"))
            put("verified_field_cleared", sendCheckJson.optBoolean("verified_field_cleared", false))
            if (sendCheckJson.has("send_candidates")) put("send_candidates", sendCheckJson.optJSONArray("send_candidates"))
        }.toString(2)
    }

    private suspend fun tapSpecialLayerKey(
        svc: ArchCodeAccessibilityService,
        imeRoot: AccessibilityNodeInfo,
        specialName: String
    ): Boolean {
        val node = findImeKeyNode(imeRoot, ImeKeyboardMath.resolveSpecialKeyLabels(specialName))
            ?: return false
        return tapNodePhysically(svc, node, durationMs = 12L)
    }

    private suspend fun tapNodePhysically(
        svc: ArchCodeAccessibilityService,
        node: AccessibilityNodeInfo,
        durationMs: Long = 12L
    ): Boolean {
        val bounds = Rect().apply { node.getBoundsInScreen(this) }
        if (!bounds.isEmpty && bounds.centerX() > 0 && bounds.centerY() > 0) {
            if (svc.dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat(), durationMs)) {
                return true
            }
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun collectImeKeyNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= 120) return
            val label = nodeDisplayLabel(node)
            val bounds = Rect().apply { node.getBoundsInScreen(this) }
            if (node.isVisibleToUser && label.isNotBlank() && !bounds.isEmpty && bounds.width() > 16 && bounds.height() > 16) {
                if (node.isClickable || node.childCount == 0) {
                    out.add(node)
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return out
    }

    private fun findImeKeyNode(root: AccessibilityNodeInfo, candidates: List<String>): AccessibilityNodeInfo? {
        val lowerCands = candidates.map { it.lowercase() }
        val exactMatches = mutableListOf<AccessibilityNodeInfo>()
        val containsMatches = mutableListOf<AccessibilityNodeInfo>()

        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser) {
                val txt = node.text?.toString()?.trim().orEmpty().lowercase()
                val desc = node.contentDescription?.toString()?.trim().orEmpty().lowercase()
                if (txt.isNotEmpty() || desc.isNotEmpty()) {
                    val isExact = lowerCands.any { it == desc || it == txt }
                    val isPartial = !isExact && lowerCands.any { c ->
                        c.length >= 3 && (c in desc || c in txt)
                    }
                    if (isExact) exactMatches.add(node)
                    else if (isPartial) containsMatches.add(node)
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return exactMatches.firstOrNull { it.isClickable }
            ?: exactMatches.firstOrNull()
            ?: containsMatches.firstOrNull { it.isClickable }
            ?: containsMatches.firstOrNull()
    }

    private fun findImeActionKey(imeRoot: AccessibilityNodeInfo, imeBounds: Rect): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser) {
                val label = nodeDisplayLabel(node)
                val vid = node.viewIdResourceName?.substringAfter(":id/").orEmpty().lowercase()
                val bounds = Rect().apply { node.getBoundsInScreen(this) }
                val inBottomRight = imeBounds.isEmpty ||
                    (bounds.centerX() >= imeBounds.left + imeBounds.width() * 0.72f &&
                        bounds.centerY() >= imeBounds.top + imeBounds.height() * 0.65f)
                val labelHit = ImeKeyboardMath.isKeyboardActionSendLabel(label)
                val idHit = "key_pos_ime_action" in vid || "ime_action" in vid || "enter" in vid || "action_key" in vid
                if (labelHit || idHit) {
                    var score = if (labelHit) 60 else 45
                    if (idHit) score += 30
                    if (inBottomRight) score += 25
                    if (node.isClickable) score += 10
                    if ("send" in label.lowercase()) score += 20
                    if (score > bestScore) {
                        bestScore = score
                        best = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(imeRoot)
        return best
    }

    fun findSendButtonCandidates(appRoot: AccessibilityNodeInfo, customQuery: String = ""): List<SendButtonCandidate> {
        val out = mutableListOf<SendButtonCandidate>()
        val customLower = customQuery.trim().lowercase()

        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= 40) return
            if (node.isVisibleToUser) {
                val txt = node.text?.toString().orEmpty()
                val desc = node.contentDescription?.toString().orEmpty()
                val vid = node.viewIdResourceName.orEmpty()
                val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                var score = ImeKeyboardMath.scoreSendButtonCandidate(
                    text = txt,
                    contentDesc = desc,
                    viewId = vid,
                    className = cls,
                    isEditable = node.isEditable,
                    isClickable = node.isClickable
                )
                if (customLower.isNotBlank() &&
                    (customLower in txt.lowercase() || customLower in desc.lowercase() || customLower in vid.lowercase()) &&
                    !node.isEditable
                ) {
                    score = maxOf(score, 85)
                }
                if (score >= 45) {
                    val b = Rect().apply { node.getBoundsInScreen(this) }
                    if (!b.isEmpty && b.width() > 8 && b.height() > 8) {
                        out.add(
                            SendButtonCandidate(
                                score = score,
                                text = txt.take(40),
                                contentDesc = desc.take(60),
                                viewId = vid.substringAfter(":id/").take(40),
                                className = cls,
                                enabled = node.isEnabled,
                                bounds = b
                            )
                        )
                    }
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(appRoot)
        return out.sortedWith(compareByDescending<SendButtonCandidate> { it.enabled }.thenByDescending { it.score })
    }

    private fun findNodeMatchingBounds(root: AccessibilityNodeInfo, target: Rect): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestDist = Int.MAX_VALUE
        fun dfs(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isVisibleToUser && node.isEnabled) {
                val b = Rect().apply { node.getBoundsInScreen(this) }
                val dist = abs(b.centerX() - target.centerX()) + abs(b.centerY() - target.centerY()) +
                    abs(b.width() - target.width()) + abs(b.height() - target.height())
                if (dist < bestDist && dist <= 24) {
                    bestDist = dist
                    best = node
                }
            }
            for (i in 0 until node.childCount) {
                dfs(node.getChild(i))
            }
        }
        dfs(root)
        return best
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

    private fun nodeDisplayLabel(node: AccessibilityNodeInfo): String {
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (desc.isNotEmpty()) return desc
        return node.text?.toString()?.trim().orEmpty()
    }

    private fun rectToJson(r: Rect): JSONObject = JSONObject()
        .put("left", r.left)
        .put("top", r.top)
        .put("right", r.right)
        .put("bottom", r.bottom)

    private fun candidateToJson(c: SendButtonCandidate): JSONObject = JSONObject().apply {
        put("score", c.score)
        put("enabled", c.enabled)
        if (c.text.isNotBlank()) put("text", c.text)
        if (c.contentDesc.isNotBlank()) put("content_desc", c.contentDesc)
        if (c.viewId.isNotBlank()) put("view_id", c.viewId)
        put("class", c.className)
        put("center_x", c.bounds.centerX())
        put("center_y", c.bounds.centerY())
    }
}
