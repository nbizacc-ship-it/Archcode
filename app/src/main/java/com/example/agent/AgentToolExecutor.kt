package com.example.agent

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.computeruse.AccessibilityController
import com.example.computeruse.AppAndBrowserController
import com.example.computeruse.ComputerUseToolRegistry
import com.example.computeruse.ImeKeyboardController
import com.example.computeruse.PhoneNodePowerController
import com.example.computeruse.RegisteredToolSpec
import com.example.computeruse.SafFileController
import com.example.computeruse.SafetyPolicyManager
import com.example.computeruse.ScreenCaptureManager
import com.example.computeruse.TerminalExecutionEngine
import com.example.data.local.AppDatabase
import com.example.data.local.ToolExecutionLogEntity
import com.example.data.network.GitHubRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resumeWithException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class AgentToolExecutor(
    private val context: Context,
    private val port: Int = 8082
) {
    private val appContext = context.applicationContext
    private val mcpClient = McpClientManager()
    private val githubRepo = GitHubRepository()
    private val db = AppDatabase.getInstance(appContext)
    private val auditScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val safFiles = SafFileController(appContext, port)
    val appBrowser = AppAndBrowserController(appContext, port)
    val terminal = TerminalExecutionEngine(appContext).also {
        SafetyPolicyManager.attachTerminalEngine(it)
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val workspaceDir: File
        get() = safFiles.workspaceDir

    fun resolveSafeWorkspaceFile(rawPath: String): File? {
        val cleaned = rawPath.trim().trimStart('/').ifBlank { "index.html" }
        val rootCanonical = workspaceDir.canonicalFile
        val target = File(rootCanonical, cleaned).canonicalFile
        if (!target.path.startsWith(rootCanonical.path + File.separator) && target != rootCanonical) {
            return null
        }
        return target
    }

    fun listWorkspaceFiles(): List<AgentWorkspaceFile> {
        val root = workspaceDir.canonicalFile
        val internal = if (root.exists()) {
            root.walkTopDown()
                .filter { it.isFile }
                .map { file ->
                    val rel = file.canonicalPath.removePrefix(root.path).trimStart(File.separatorChar)
                        .replace(File.separatorChar, '/')
                    AgentWorkspaceFile(
                        path = rel,
                        sizeBytes = file.length(),
                        modifiedAtMs = file.lastModified(),
                        previewUrl = "http://127.0.0.1:$port/preview/${SafFileController.encodePreviewPath(rel)}"
                    )
                }
                .toList()
        } else {
            emptyList()
        }
        val internalPaths = internal.map { it.path }.toSet()
        val sharedRoot = runCatching { File("/storage/emulated/0/Documents/ArchCode").canonicalFile }.getOrNull()
        val shared = if (sharedRoot != null && sharedRoot.exists() && sharedRoot.isDirectory) {
            runCatching {
                sharedRoot.walkTopDown()
                    .maxDepth(4)
                    .filter { it.isFile && !it.name.startsWith(".") && it.name != "opencode.json" && it.name != "AGENTS.md" && it.name != "RSI.md" }
                    .map { file ->
                        val rel = file.relativeTo(sharedRoot).path.replace(File.separatorChar, '/')
                        AgentWorkspaceFile(
                            path = rel,
                            sizeBytes = file.length(),
                            modifiedAtMs = file.lastModified(),
                            previewUrl = "http://127.0.0.1:$port/preview/${SafFileController.encodePreviewPath(rel)}"
                        )
                    }
                    .filterNot { it.path in internalPaths }
                    .take(120)
                    .toList()
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return (internal + shared).sortedByDescending { it.modifiedAtMs }
    }

    fun deleteWorkspaceFile(path: String): Boolean {
        val trimmed = path.trim()
        if (trimmed.isBlank() || SafFileController.isWorkspaceRootPath(trimmed)) return false
        val file = resolveSafeWorkspaceFile(trimmed) ?: return false
        if (file == workspaceDir.canonicalFile) return false
        val ok = runCatching { file.exists() && file.delete() }.getOrDefault(false)
        if (ok) AgentRepository.bumpWorkspaceVersion()
        return ok
    }

    fun activeToolSpecs(config: AgentConfig): List<RegisteredToolSpec> {
        val enabledMcpIds = config.mcpServers.filter { it.isEnabled }.map { it.id }.toSet()
        return ComputerUseToolRegistry.allTools.filter { spec ->
            when (spec.canonicalName) {
                "ui.tap", "ui.double_tap", "ui.long_press", "ui.scroll", "ui.swipe", "ui.drag", "ui.pinch" ->
                    config.allowComputerUse && ("mcp_human_gestures" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "ui.type_text", "ui.text_action", "ui.get_keyboard", "ui.type_gboard", "ui.tap_key", "ui.check_send" ->
                    config.allowComputerUse && ("mcp_human_typing" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "ui.get_hierarchy", "ui.find_element", "device.get_screen", "device.capture_screen" ->
                    config.allowComputerUse && ("mcp_screen_vision" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "device.press_back", "device.press_home", "device.global_action" ->
                    (config.allowComputerUse || config.allowPhoneTools) && ("mcp_system_nav" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "device.list_apps", "device.launch_app" ->
                    (config.allowComputerUse || config.allowPhoneTools) && ("mcp_app_launcher" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "browser.open_url" ->
                    (config.allowPhoneTools || config.allowComputerUse) && ("mcp_app_launcher" in enabledMcpIds || "mcp_comms_drafts" in enabledMcpIds || "mcp_phone_bridge" in enabledMcpIds)
                "device.get_screen_state", "device.keep_awake", "device.release_awake", "device.wait" ->
                    config.allowPhoneTools && ("mcp_background_node" in enabledMcpIds || "mcp_phone_bridge" in enabledMcpIds)
                "device.get_audio_state", "device.set_volume", "device.media_control" ->
                    config.allowPhoneTools && "mcp_media_audio" in enabledMcpIds
                "device.create_alarm_or_timer" ->
                    config.allowPhoneTools && "mcp_scheduler_alarms" in enabledMcpIds
                "device.compose_draft" ->
                    config.allowPhoneTools && "mcp_comms_drafts" in enabledMcpIds
                "device.clipboard_read", "device.clipboard_write" ->
                    config.allowPhoneTools && ("mcp_phone_bridge" in enabledMcpIds || "mcp_human_typing" in enabledMcpIds)
                "device.notify" ->
                    config.allowPhoneTools && ("mcp_phone_bridge" in enabledMcpIds || "mcp_background_node" in enabledMcpIds || "mcp_scheduler_alarms" in enabledMcpIds)
                "device.get_info" ->
                    config.allowPhoneTools && "mcp_phone_bridge" in enabledMcpIds
                "terminal.execute", "terminal.get_process", "terminal.stop_process" ->
                    config.allowComputerUse && ("mcp_termux_shell" in enabledMcpIds || "mcp_computer_use" in enabledMcpIds)
                "agent.spawn_subagents" ->
                    config.subAgentsEnabled
                else -> when (spec.category) {
                    "Files" -> "mcp_localhost_fs" in enabledMcpIds || config.allowComputerUse
                    "Browser & Web" -> config.allowWebTools && "mcp_web_github" in enabledMcpIds
                    else -> true
                }
            }
        }
    }

    fun buildAgentSystemPrompt(
        baseSystemPrompt: String,
        config: AgentConfig,
        nativeToolsMode: Boolean = false,
        compactMode: Boolean = false,
        rsiPromptSlice: String = "",
        graphHintsSlice: String = ""
    ): String {
        val activeSpecs = activeToolSpecs(config)
        if (compactMode) {
            val skillNames = config.skills.filter { it.isEnabled }.joinToString(", ") { it.name }
            return buildString {
                appendLine("You are ArchCode Mobile Agent on Android. Localhost preview: http://127.0.0.1:$port/preview/.")
                appendLine("Use live tools immediately (files_write for web apps, device_get_info/device_get_screen_state for phone state, ui_* for unlocked screen control, agent_spawn_subagents to delegate up to 3 parallel safe read/research subtasks). Never claim to bypass a secure lock screen.")
                if (skillNames.isNotBlank()) appendLine("Skills: $skillNames.")
                if (rsiPromptSlice.isNotBlank()) appendLine(rsiPromptSlice.trim())
                if (graphHintsSlice.isNotBlank()) appendLine(graphHintsSlice.trim())
                if (baseSystemPrompt.isNotBlank()) appendLine(baseSystemPrompt.trim().take(400))
                if (!nativeToolsMode) {
                    appendLine("Tools: " + activeSpecs.joinToString(", ") { it.wireName })
                }
            }.trim()
        }

        val toolLines = buildString {
            activeSpecs.forEach { t ->
                val paramsHint = if (t.params.isEmpty()) "{}" else t.params.joinToString(", ") {
                    "${it.name}:${it.type}${if (it.required) "*" else ""}"
                }
                appendLine("- `${t.wireName}` (alias `${t.canonicalName}`, ${t.category}): ${t.description} Params: `$paramsHint`")
            }
            config.mcpServers.filter { it.isEnabled && !it.isBuiltIn && it.discoveredTools.isNotEmpty() }.forEach { srv ->
                srv.discoveredTools.forEach { remoteTool ->
                    appendLine("- `mcp:${srv.id}:${remoteTool}` (MCP ${srv.name}): Remote MCP tool on ${srv.url}.")
                }
            }
        }

        val activeSkills = config.skills.filter { it.isEnabled }
        val skillsBlock = if (activeSkills.isEmpty()) {
            "(No active extra skills)"
        } else {
            activeSkills.joinToString("\n") { s -> "- **${s.name}**: ${s.instructions}" }
        }

        val accState = AccessibilityController.refreshSystemPermissionState(appContext)
        val screenState = ScreenCaptureManager.state.value
        val lockJson = runCatching { JSONObject(PhoneNodePowerController.getScreenAndLockState(appContext)) }.getOrDefault(JSONObject())
        val screenOn = lockJson.optBoolean("screen_on", true)
        val deviceLocked = lockJson.optBoolean("device_locked", false)
        val wakeHeld = lockJson.optBoolean("wakelock_held", false)

        return buildString {
            appendLine(config.systemInstructions.replace("8082", port.toString()))
            if (baseSystemPrompt.isNotBlank()) {
                appendLine()
                appendLine("Additional Session Context:")
                appendLine(baseSystemPrompt.trim())
            }
            appendLine()
            appendLine("CURRENT DEVICE PERMISSION SNAPSHOT:")
            appendLine("- Accessibility UI Control: ${if (accState.isServiceBound) "ACTIVE (${accState.activePackage})" else if (accState.isEnabledInSettings) "ENABLED (waiting bind)" else "NOT GRANTED (user must enable in Settings)"}")
            appendLine("- Screen Capture Vision: ${if (screenState.isCaptureActive) "ACTIVE (${screenState.lastCaptureWidth}x${screenState.lastCaptureHeight})" else "NOT GRANTED"}")
            appendLine("- Screen & Lock State: ${if (screenOn) "ON" else "OFF"} · ${if (deviceLocked) "LOCKED (headless only until unlocked)" else "UNLOCKED"} · WakeLock: ${if (wakeHeld) "HELD" else "OFF"}")
            appendLine("- Localhost Workspace & Preview Base: http://127.0.0.1:$port/preview/")
            appendLine()
            appendLine("ACTIVE SKILLS:")
            appendLine(skillsBlock)
            if (rsiPromptSlice.isNotBlank()) {
                appendLine()
                appendLine(rsiPromptSlice.trim())
            }
            if (graphHintsSlice.isNotBlank()) {
                appendLine()
                appendLine(graphHintsSlice.trim())
            }
            if (!nativeToolsMode) {
                appendLine()
                appendLine("AVAILABLE LIVE TOOLS:")
                appendLine(toolLines.trimEnd())
            } else {
                appendLine()
                appendLine("TOOL INVOCATION MODE: Native function declarations are attached to this session. Invoke them via structured function calls with valid JSON arguments matching their parameter schemas.")
            }
        }
    }

    suspend fun executeToolCall(
        call: AgentToolCall,
        config: AgentConfig,
        taskId: String? = null,
        stepIndex: Int = 0
    ): String {
        val startedMs = System.currentTimeMillis()
        if (SafetyPolicyManager.isStopRequested()) {
            return JSONObject().put("ok", false).put("error", "Execution aborted: Emergency STOP is active.").toString(2)
        }

        val args = parseArgsJsonObject(call.argsJson)
        if (args == null) {
            val err = JSONObject().apply {
                put("ok", false)
                put("error", "Invalid JSON arguments for '${call.name}'. Supply a valid JSON object matching the tool schema.")
            }.toString()
            recordExecutionAudit(taskId, stepIndex, call.name, JSONObject(), err, false, true, System.currentTimeMillis() - startedMs)
            return err
        }
        val spec = ComputerUseToolRegistry.findSpec(call.name)

        if (spec == null && call.name.startsWith("mcp:")) {
            val mcpRes = execRemoteMcp(call.name, args, config)
            recordExecutionAudit(taskId, stepIndex, call.name, args, mcpRes, false, true, System.currentTimeMillis() - startedMs)
            return mcpRes
        }

        if (spec == null) {
            val err = JSONObject().apply {
                put("ok", false)
                put("error", "Unknown tool '${call.name}'.")
            }.toString(2)
            recordExecutionAudit(taskId, stepIndex, call.name, args, err, false, true, System.currentTimeMillis() - startedMs)
            return err
        }

        val validationError = ComputerUseToolRegistry.validateArgs(spec, args)
        if (validationError != null) {
            val err = JSONObject().put("ok", false).put("error", validationError).toString(2)
            recordExecutionAudit(taskId, stepIndex, spec.canonicalName, args, err, false, true, System.currentTimeMillis() - startedMs)
            return err
        }

        SafetyPolicyManager.setConfirmationPolicy(config.requireApprovalForConsequential)
        val approvalReason = SafetyPolicyManager.shouldPromptUser(spec, args)
        var requiredApproval = false
        var approved = true
        if (approvalReason != null) {
            requiredApproval = true
            approved = SafetyPolicyManager.requestUserApproval(spec, approvalReason, args)
            if (!approved) {
                val denied = JSONObject().apply {
                    put("ok", false)
                    put("denied_by_user", true)
                    put("error", "User denied or timed out approval for '${spec.canonicalName}': $approvalReason")
                }.toString(2)
                recordExecutionAudit(taskId, stepIndex, spec.canonicalName, args, denied, true, false, System.currentTimeMillis() - startedMs)
                return denied
            }
        }

        val result = try {
            withTimeoutOrNull(spec.timeoutMs) {
                dispatchCanonicalTool(spec.canonicalName, args, config)
            } ?: JSONObject().apply {
                put("ok", false)
                put("error", "Tool '${spec.canonicalName}' timed out after ${spec.timeoutMs}ms.")
            }.toString()
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Throwable) {
            JSONObject().apply {
                put("ok", false)
                put("error", "Tool '${spec.canonicalName}' failed (${ex.javaClass.simpleName}): ${ex.message ?: "unexpected error"}")
            }.toString()
        }

        val elapsed = System.currentTimeMillis() - startedMs
        recordExecutionAudit(taskId, stepIndex, spec.canonicalName, args, result, requiredApproval, approved, elapsed)
        return result
    }

    private suspend fun dispatchCanonicalTool(
        canonicalName: String,
        args: JSONObject,
        config: AgentConfig
    ): String {
        return when (canonicalName) {
            // Device tools
            "device.get_info" -> appBrowser.getDeviceInfo()
            "device.list_apps" -> appBrowser.listApps(
                filter = args.optString("filter", ""),
                includeSystem = args.optBoolean("include_system", true)
            )
            "device.launch_app" -> {
                val target = args.optString("app").ifBlank { args.optString("package_name") }
                appBrowser.launchApp(target)
            }
            "device.get_screen" -> execDeviceGetScreen()
            "device.capture_screen" -> ScreenCaptureManager.captureScreen(appContext, port)
            "device.press_back" -> AccessibilityController.pressBack()
            "device.press_home" -> AccessibilityController.pressHome()
            "device.wait" -> appBrowser.waitMs(args.optLong("ms", 1000L))
            "device.clipboard_read" -> execClipboardRead()
            "device.clipboard_write" -> execClipboardWrite(args)
            "device.notify" -> execAppNotify(args)
            "device.global_action" -> AccessibilityController.globalAction(args.optString("action", "back"))
            "device.get_screen_state" -> PhoneNodePowerController.getScreenAndLockState(appContext)
            "device.keep_awake" -> PhoneNodePowerController.acquireWakeLock(appContext, args.optInt("duration_sec", 180))
            "device.release_awake" -> PhoneNodePowerController.releaseWakeLock()
            "device.get_audio_state" -> PhoneNodePowerController.getAudioState(appContext)
            "device.set_volume" -> PhoneNodePowerController.setVolume(
                context = appContext,
                streamName = args.optString("stream", "media"),
                percent = args.optInt("percent", 50)
            )
            "device.media_control" -> PhoneNodePowerController.mediaControl(appContext, args.optString("action", "play_pause"))
            "device.create_alarm_or_timer" -> PhoneNodePowerController.createAlarmOrTimer(
                context = appContext,
                mode = args.optString("mode", "alarm"),
                hour = args.optInt("hour", 8),
                minute = args.optInt("minute", 0),
                durationSec = args.optInt("duration_sec", 60),
                label = args.optString("label", "")
            )
            "device.compose_draft" -> PhoneNodePowerController.composeDraft(
                context = appContext,
                channel = args.optString("channel", "share"),
                recipient = args.optString("recipient", ""),
                subject = args.optString("subject", ""),
                body = args.optString("body", "")
            )

            // UI Automation tools
            "ui.get_hierarchy" -> AccessibilityController.getHierarchy(
                maxDepth = args.optInt("max_depth", 10),
                includeInvisible = args.optBoolean("include_invisible", false)
            )
            "ui.find_element" -> AccessibilityController.findElement(
                query = args.optString("query"),
                matchBy = args.optString("by", "any"),
                index = args.optInt("index", 0)
            )
            "ui.tap" -> AccessibilityController.tap(
                x = if (args.has("x")) args.optDouble("x", -1.0).toFloat() else -1f,
                y = if (args.has("y")) args.optDouble("y", -1.0).toFloat() else -1f,
                text = args.optString("text", ""),
                viewId = args.optString("view_id", ""),
                elementId = args.optInt("element_id", -1)
            )
            "ui.double_tap" -> AccessibilityController.doubleTap(
                x = if (args.has("x")) args.optDouble("x", -1.0).toFloat() else -1f,
                y = if (args.has("y")) args.optDouble("y", -1.0).toFloat() else -1f,
                text = args.optString("text", ""),
                viewId = args.optString("view_id", ""),
                intervalMs = args.optLong("interval_ms", 40L),
                elementId = args.optInt("element_id", -1)
            )
            "ui.long_press" -> AccessibilityController.longPress(
                x = if (args.has("x")) args.optDouble("x", -1.0).toFloat() else -1f,
                y = if (args.has("y")) args.optDouble("y", -1.0).toFloat() else -1f,
                text = args.optString("text", ""),
                viewId = args.optString("view_id", ""),
                durationMs = args.optLong("duration_ms", 650L),
                elementId = args.optInt("element_id", -1)
            )
            "ui.type_text" -> AccessibilityController.typeText(
                text = args.optString("text", ""),
                targetHint = args.optString("target_hint", ""),
                viewId = args.optString("view_id", ""),
                clearFirst = args.optBoolean("clear_first", true),
                submit = args.optBoolean("submit", false),
                humanLike = args.optBoolean("human_like", false),
                elementId = args.optInt("element_id", -1)
            )
            "ui.get_keyboard" -> ImeKeyboardController.getKeyboardState()
            "ui.type_gboard" -> ImeKeyboardController.typeViaGboard(
                text = args.optString("text", ""),
                targetHint = args.optString("target_hint", ""),
                viewId = args.optString("view_id", ""),
                clearFirst = args.optBoolean("clear_first", true),
                autoSend = args.optBoolean("auto_send", false),
                humanLike = args.optBoolean("human_like", false)
            )
            "ui.tap_key" -> ImeKeyboardController.tapKey(args.optString("key", ""))
            "ui.check_send" -> ImeKeyboardController.checkAndMaybeSend(
                autoTap = args.optBoolean("tap", false),
                customQuery = args.optString("query", "")
            )
            "ui.text_action" -> AccessibilityController.textAction(args.optString("action", "paste"))
            "ui.scroll" -> AccessibilityController.scroll(args.optString("direction", "down"))
            "ui.swipe" -> AccessibilityController.swipe(
                startX = args.optDouble("start_x", 500.0).toFloat(),
                startY = args.optDouble("start_y", 1200.0).toFloat(),
                endX = args.optDouble("end_x", 500.0).toFloat(),
                endY = args.optDouble("end_y", 400.0).toFloat(),
                durationMs = args.optLong("duration_ms", 110L),
                curved = args.optBoolean("curved", false)
            )
            "ui.drag" -> AccessibilityController.dragAndDrop(
                startX = args.optDouble("start_x", 300.0).toFloat(),
                startY = args.optDouble("start_y", 1000.0).toFloat(),
                endX = args.optDouble("end_x", 700.0).toFloat(),
                endY = args.optDouble("end_y", 600.0).toFloat(),
                holdMs = args.optLong("hold_ms", 150L),
                moveMs = args.optLong("move_ms", 180L)
            )
            "ui.pinch" -> AccessibilityController.pinchZoom(
                direction = args.optString("direction", "in"),
                centerX = if (args.has("center_x")) args.optDouble("center_x", -1.0).toFloat() else -1f,
                centerY = if (args.has("center_y")) args.optDouble("center_y", -1.0).toFloat() else -1f,
                distancePx = args.optDouble("distance_px", 220.0).toFloat(),
                durationMs = args.optLong("duration_ms", 140L)
            )

            // File System & Workspace tools
            "files.list" -> safFiles.listFiles(args.optString("path", ""))
            "files.read" -> safFiles.readFile(args.optString("path", ""))
            "files.write" -> safFiles.writeFile(
                rawPath = args.optString("path", "index.html"),
                content = args.optString("content", "")
            )
            "files.create_directory" -> safFiles.createDirectory(args.optString("path", ""))
            "files.copy" -> safFiles.copyFile(
                sourcePath = args.optString("source_path", ""),
                destPath = args.optString("dest_path", "")
            )
            "files.move" -> safFiles.moveFile(
                sourcePath = args.optString("source_path", ""),
                destPath = args.optString("dest_path", "")
            )
            "files.rename" -> safFiles.renameFile(
                rawPath = args.optString("path", ""),
                newName = args.optString("new_name", "")
            )
            "files.delete" -> safFiles.deleteFile(args.optString("path", ""))

            // Browser, Web & GitHub tools
            "browser.open_url" -> appBrowser.openUrl(args.optString("url", ""))
            "browser.get_page_content" -> {
                if (config.allowWebTools) appBrowser.getPageContent(args.optString("url", ""))
                else JSONObject().put("ok", false).put("error", "Web tools are disabled in Agent Hub.").toString(2)
            }
            "web.search" -> {
                if (config.allowWebTools) execWebSearch(args)
                else JSONObject().put("ok", false).put("error", "Web tools are disabled in Agent Hub.").toString(2)
            }
            "github.repo" -> {
                if (config.allowWebTools) execGitHubRepo(args)
                else JSONObject().put("ok", false).put("error", "Web tools are disabled in Agent Hub.").toString(2)
            }

            // Controlled Terminal tools
            "terminal.execute" -> terminal.execute(
                command = args.optString("command", ""),
                timeoutSec = args.optInt("timeout_sec", 20)
            )
            "terminal.get_process" -> terminal.getProcess(args.optString("process_id", ""))
            "terminal.stop_process" -> terminal.stopProcess(args.optString("process_id", ""))

            else -> JSONObject().put("ok", false).put("error", "Unimplemented tool '$canonicalName'").toString(2)
        }
    }

    private suspend fun execDeviceGetScreen(): String {
        val accJson = runCatching { JSONObject(AccessibilityController.getHierarchy()) }.getOrDefault(JSONObject())
        val elementCount = accJson.optInt("element_count", 0)
        val screenState = ScreenCaptureManager.state.value
        val canUseA11yFallback = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
            com.example.computeruse.ArchCodeAccessibilityService.instance != null
        val shouldCaptureScreenshot = screenState.isCaptureActive || (canUseA11yFallback && elementCount < 4)
        val captureJson = if (shouldCaptureScreenshot) {
            runCatching { JSONObject(ScreenCaptureManager.captureScreen(appContext, port)) }.getOrNull()
        } else null
        val captureOk = captureJson?.optBoolean("ok", false) == true

        val out = JSONObject().apply {
            put("ok", accJson.optBoolean("ok", false) || captureOk)
            put("accessibility_available", accJson.optBoolean("ok", false))
            put("screen_capture_available", screenState.isCaptureActive || captureOk)
            if (accJson.has("compact_tree")) put("compact_tree", accJson.optString("compact_tree"))
            put("ui_hierarchy", accJson)
            if (captureJson != null) put("screen_capture", captureJson)
            if (!accJson.optBoolean("ok", false) && !captureOk) {
                put("requires_permission", "ACCESSIBILITY_OR_MEDIA_PROJECTION")
                put("error", "Neither Accessibility UI Control nor Screen Capture is granted yet. Ask the user to enable them in Control Hub.")
            }
        }
        return out.toString(2)
    }

    private suspend fun recordExecutionAudit(
        taskId: String?,
        stepIndex: Int,
        toolName: String,
        args: JSONObject,
        result: String,
        requiredApproval: Boolean,
        approved: Boolean,
        durationMs: Long
    ) {
        val parsed = runCatching { JSONObject(result) }.getOrNull()
        val isErr = if (parsed != null && parsed.has("ok")) !parsed.optBoolean("ok", true) else result.startsWith("Error:")
        val summary = result.lines().firstOrNull { it.trim().isNotBlank() && it.trim() != "{" }?.take(140) ?: result.take(140)
        AgentRepository.recordToolLog(toolName, summary, isError = isErr)
        SafetyPolicyManager.recordAction(toolName, if (isErr) "error" else "ok", summary, isError = isErr)
        auditScope.launch {
            runCatching {
                db.taskDao().insertToolLog(
                    ToolExecutionLogEntity(
                        id = "log_${UUID.randomUUID().toString().take(10)}",
                        taskId = taskId,
                        stepIndex = stepIndex,
                        toolName = toolName,
                        argsSummary = args.toString().take(300),
                        resultSummary = summary,
                        isError = isErr,
                        requiredApproval = requiredApproval,
                        approved = approved,
                        durationMs = durationMs
                    )
                )
            }
        }
    }

    private suspend fun execWebSearch(args: JSONObject): String = withContext(Dispatchers.IO) {
        val query = args.optString("query").trim()
        if (query.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "'query' is required.").toString(2)
        val encoded = URLEncoder.encode(query, "UTF-8")
        val sb = StringBuilder()

        runCatching {
            val req = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .addHeader("User-Agent", "ArchCode-Agent/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val abs = obj.optString("AbstractText")
                    val absUrl = obj.optString("AbstractURL")
                    if (abs.isNotBlank()) sb.appendLine("DuckDuckGo Instant Answer: $abs ($absUrl)")
                    val topics = obj.optJSONArray("RelatedTopics") ?: JSONArray()
                    var count = 0
                    for (i in 0 until topics.length()) {
                        if (count >= 4) break
                        val t = topics.optJSONObject(i) ?: continue
                        val text = t.optString("Text")
                        val firstUrl = t.optString("FirstURL")
                        if (text.isNotBlank()) {
                            sb.appendLine("- $text ($firstUrl)")
                            count++
                        }
                    }
                }
            }
        }

        if (sb.length < 120) {
            runCatching {
                val req = Request.Builder()
                    .url("https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=4&namespace=0&format=json")
                    .addHeader("User-Agent", "ArchCode-Agent/1.0")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val titles = arr.optJSONArray(1) ?: JSONArray()
                        val descs = arr.optJSONArray(2) ?: JSONArray()
                        val urls = arr.optJSONArray(3) ?: JSONArray()
                        for (i in 0 until titles.length()) {
                            val t = titles.optString(i)
                            val d = descs.optString(i)
                            val u = urls.optString(i)
                            if (t.isNotBlank()) sb.appendLine("- Wikipedia: $t — $d ($u)")
                        }
                    }
                }
            }
        }

        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/search/repositories?q=$encoded&sort=stars&per_page=3")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("User-Agent", "ArchCode-Agent/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val full = item.optString("full_name")
                        val stars = item.optInt("stargazers_count", 0)
                        val desc = item.optString("description")
                        if (full.isNotBlank()) sb.appendLine("- GitHub: $full ($stars★) — $desc")
                    }
                }
            }
        }

        if (sb.isBlank()) "No results found for '$query'." else sb.toString().trim()
    }

    private suspend fun execGitHubRepo(args: JSONObject): String {
        val (owner, repo) = parseGitHubRepoSpec(args.optString("repo"))
            ?: return JSONObject().put("ok", false).put("error", "Provide repo as 'owner/repo'.").toString(2)
        val branch = args.optString("branch", "main").ifBlank { "main" }
        val path = args.optString("path", "").trim('/')

        return if (path.isBlank()) {
            val meta = githubRepo.fetchRepoMeta(owner, repo).getOrNull()
            val targetBranch = meta?.defaultBranch ?: branch
            val items = githubRepo.fetchContents(owner, repo, "", targetBranch)
                .getOrElse { return JSONObject().put("ok", false).put("error", "${it.message}").toString(2) }
            buildString {
                if (meta != null) {
                    appendLine("${meta.owner}/${meta.repo} (${meta.stars}★, branch: $targetBranch): ${meta.description}")
                }
                appendLine("Files:")
                items.take(40).forEach { item -> appendLine("- [${item.type}] ${item.path}") }
            }.trim()
        } else {
            val fileRes = githubRepo.fetchFileContent(owner, repo, path, branch)
            fileRes.fold(
                onSuccess = { fc ->
                    if (fc.isBinary) "Binary file (${fc.path}, ${fc.sizeBytes} bytes)"
                    else if (fc.text.length > 8000) fc.text.take(8000) + "\n...[truncated]" else fc.text
                },
                onFailure = {
                    val items = githubRepo.fetchContents(owner, repo, path, branch)
                        .getOrElse { err -> return "Error: ${err.message}" }
                    items.take(40).joinToString("\n") { "- [${it.type}] ${it.path}" }
                }
            )
        }
    }

    private suspend fun execClipboardRead(): String = withMainLooper {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.coerceToText(appContext)?.toString().orEmpty()
        } else {
            ""
        }
        JSONObject().put("ok", true).put("text", text).toString(2)
    }

    private suspend fun execClipboardWrite(args: JSONObject): String {
        val text = args.optString("text", "")
        if (text.isBlank()) return JSONObject().put("ok", false).put("error", "'text' is required.").toString(2)
        return withMainLooper {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ArchCode Agent", text))
            JSONObject().put("ok", true).put("copied_chars", text.length).toString(2)
        }
    }

    private fun execAppNotify(args: JSONObject): String {
        val title = args.optString("title", "ArchCode Agent").ifBlank { "ArchCode Agent" }
        val message = args.optString("message", "").ifBlank { "Task completed." }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                return JSONObject().put("ok", false).put("error", "Notification permission not granted yet.").toString(2)
            }
        }
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel("archcode_agent_alerts", "Agent Alerts", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val notif = NotificationCompat.Builder(appContext, "archcode_agent_alerts")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        return runCatching {
            nm.notify((System.currentTimeMillis() and 0xFFFF).toInt(), notif)
            JSONObject().put("ok", true).put("title", title).put("message", message).toString()
        }.getOrElse { ex ->
            JSONObject().put("ok", false).put("error", "Failed to show notification: ${ex.message}").toString()
        }
    }

    private suspend fun execRemoteMcp(
        compositeName: String,
        args: JSONObject,
        config: AgentConfig
    ): String {
        val parts = compositeName.removePrefix("mcp:").split(":", limit = 2)
        if (parts.size < 2) return JSONObject().put("ok", false).put("error", "Malformed MCP tool '$compositeName'").toString()
        val serverId = parts[0]
        val toolName = parts[1]
        val server = config.mcpServers.firstOrNull { it.id == serverId && it.isEnabled }
            ?: return JSONObject().put("ok", false).put("error", "MCP server '$serverId' is not enabled.").toString()
        return mcpClient.callTool(server, toolName, args)
            .getOrElse { JSONObject().put("ok", false).put("error", "MCP '${server.name}' failed: ${it.message}").toString() }
    }

    private suspend fun <T> withMainLooper(block: () -> T): T =
        suspendCancellableCoroutine { cont ->
            val runBlock = {
                if (cont.isActive) {
                    try {
                        cont.resume(block())
                    } catch (ex: Throwable) {
                        cont.resumeWithException(ex)
                    }
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                runBlock()
            } else {
                Handler(Looper.getMainLooper()).post(runBlock)
            }
        }

    companion object {
        private val TOOL_CALL_REGEX = Regex(
            "<tool_call>\\s*([\\s\\S]*?)\\s*</tool_call>",
            RegexOption.IGNORE_CASE
        )
        private val CODE_FENCE_REGEX = Regex("^```(?:json)?\\s*([\\s\\S]*?)\\s*```$", RegexOption.IGNORE_CASE)

        internal fun parseGitHubRepoSpec(raw: String): Pair<String, String>? {
            var spec = raw.trim()
            if (spec.isEmpty()) return null
            spec = spec
                .replace(Regex("^https?://(?:www\\.)?github\\.com/", RegexOption.IGNORE_CASE), "")
                .removePrefix("github.com/")
                .trim('/')
                .removeSuffix(".git")
            val parts = spec.split("/").filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val owner = parts[0].trim()
            val repo = parts[1].trim().removeSuffix(".git")
            if (owner.isEmpty() || repo.isEmpty()) return null
            return owner to repo
        }

        internal fun stripTrailingCommasOutsideStrings(input: String): String {
            val out = StringBuilder(input.length)
            var inString = false
            var escaped = false
            var i = 0
            while (i < input.length) {
                val ch = input[i]
                if (inString) {
                    out.append(ch)
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                    i++
                    continue
                }
                if (ch == '"') {
                    inString = true
                    out.append(ch)
                    i++
                    continue
                }
                if (ch == ',') {
                    var j = i + 1
                    while (j < input.length && input[j].isWhitespace()) j++
                    if (j < input.length && (input[j] == '}' || input[j] == ']')) {
                        i = j
                        continue
                    }
                }
                out.append(ch)
                i++
            }
            return out.toString()
        }

        internal fun repairJsonCandidate(raw: String): String {
            var s = raw.trim()
            CODE_FENCE_REGEX.matchEntire(s)?.let { s = it.groupValues[1].trim() }
            val start = s.indexOf('{')
            val end = s.lastIndexOf('}')
            if (start >= 0 && end > start) {
                s = s.substring(start, end + 1)
            }
            return stripTrailingCommasOutsideStrings(s)
        }

        internal fun parseArgsJsonObject(rawArgs: String): JSONObject? {
            if (rawArgs.isBlank()) return JSONObject()
            runCatching { return JSONObject(rawArgs) }
            val repaired = repairJsonCandidate(rawArgs)
            return runCatching { JSONObject(repaired) }.getOrNull()
        }

        private val moshiParser = Moshi.Builder().build()
        private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        private val mapAdapter = moshiParser.adapter<Map<String, Any?>>(mapType)

        fun parseOpenAiToolCalls(messageObj: JSONObject?): List<AgentToolCall> {
            val arr = messageObj?.optJSONArray("tool_calls") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val tc = arr.optJSONObject(i) ?: continue
                    val id = tc.optString("id", "call_${i}_${System.currentTimeMillis()}")
                    val fn = tc.optJSONObject("function") ?: continue
                    val name = fn.optString("name").trim()
                    if (name.isBlank()) continue
                    val rawArgs = fn.opt("arguments")
                    val argsStr = when (rawArgs) {
                        is JSONObject -> rawArgs.toString()
                        is String -> rawArgs.ifBlank { "{}" }
                        else -> "{}"
                    }
                    add(AgentToolCall(name = name, argsJson = argsStr, callId = id))
                }
            }
        }

        fun parseToolCalls(modelOutput: String): List<AgentToolCall> {
            return TOOL_CALL_REGEX.findAll(modelOutput).mapNotNull { match ->
                val rawBody = match.groupValues[1].trim()
                val parsed = runCatching { mapAdapter.fromJson(rawBody) }.getOrNull()
                    ?: runCatching { mapAdapter.fromJson(repairJsonCandidate(rawBody)) }.getOrNull()
                    ?: return@mapNotNull null
                val name = (parsed["name"] as? String)?.trim().orEmpty()
                if (name.isBlank()) null
                else {
                    val argsVal = parsed["args"] ?: parsed["arguments"]
                    val argsStr = when (argsVal) {
                        is Map<*, *> -> {
                            @Suppress("UNCHECKED_CAST")
                            runCatching { mapAdapter.toJson(argsVal as Map<String, Any?>) }.getOrDefault("{}")
                        }
                        is String -> argsVal
                        else -> "{}"
                    }
                    AgentToolCall(name = name, argsJson = argsStr, callId = "xml_${UUID.randomUUID().toString().take(8)}")
                }
            }.toList()
        }

        fun stripToolCalls(modelOutput: String): String {
            return TOOL_CALL_REGEX.replace(modelOutput, "").trim()
        }
    }
}
