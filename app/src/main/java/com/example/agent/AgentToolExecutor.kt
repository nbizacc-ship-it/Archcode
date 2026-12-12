package com.example.agent

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.network.GitHubRepository
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class AgentToolExecutor(
    private val context: Context,
    private val port: Int = 8082
) {
    private val appContext = context.applicationContext
    private val mcpClient = McpClientManager()
    private val githubRepo = GitHubRepository()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val workspaceDir: File
        get() = File(appContext.filesDir, "agent_workspace").apply { mkdirs() }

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
        if (!root.exists()) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
            .map { file ->
                val rel = file.canonicalPath.removePrefix(root.path).trimStart(File.separatorChar)
                    .replace(File.separatorChar, '/')
                AgentWorkspaceFile(
                    path = rel,
                    sizeBytes = file.length(),
                    modifiedAtMs = file.lastModified(),
                    previewUrl = "http://127.0.0.1:$port/preview/$rel"
                )
            }
            .toList()
    }

    fun deleteWorkspaceFile(path: String): Boolean {
        val file = resolveSafeWorkspaceFile(path) ?: return false
        val ok = file.exists() && file.delete()
        if (ok) AgentRepository.bumpWorkspaceVersion()
        return ok
    }

    fun buildAgentSystemPrompt(
        baseSystemPrompt: String,
        config: AgentConfig
    ): String {
        val enabledMcpIds = config.mcpServers.filter { it.isEnabled }.map { it.id }.toSet()
        val toolLines = buildString {
            val activeTools = AgentSkillsCatalog.builtInTools().filter { spec ->
                when (spec.category) {
                    "Localhost Workspace" -> "mcp_localhost_fs" in enabledMcpIds
                    "Web & Research" -> config.allowWebTools && "mcp_web_github" in enabledMcpIds
                    "GitHub & Code" -> config.allowWebTools && "mcp_web_github" in enabledMcpIds
                    "Mobile Phone" -> config.allowPhoneTools && "mcp_phone_bridge" in enabledMcpIds
                    else -> true
                }
            }
            activeTools.forEach { t ->
                appendLine("- `${t.name}` (${t.category}): ${t.description} Args example: `${t.schemaHint}`")
            }
            config.mcpServers.filter { it.isEnabled && !it.isBuiltIn && it.discoveredTools.isNotEmpty() }.forEach { srv ->
                srv.discoveredTools.forEach { remoteTool ->
                    appendLine("- `mcp:${srv.id}:${remoteTool}` (MCP ${srv.name}): Remote MCP tool on ${srv.url}. Args JSON passed directly.")
                }
            }
        }

        val activeSkills = config.skills.filter { it.isEnabled }
        val skillsBlock = if (activeSkills.isEmpty()) {
            "(No active extra skills)"
        } else {
            activeSkills.joinToString("\n") { s ->
                "- **${s.name}**: ${s.instructions}"
            }
        }

        return buildString {
            appendLine(config.systemInstructions.replace("8082", port.toString()))
            if (baseSystemPrompt.isNotBlank()) {
                appendLine()
                appendLine("Additional Session Context:")
                appendLine(baseSystemPrompt.trim())
            }
            appendLine()
            appendLine("ACTIVE SKILLS:")
            appendLine(skillsBlock)
            appendLine()
            appendLine("AVAILABLE PRELOADED TOOLS (Localhost URL base: http://127.0.0.1:$port/preview/):")
            appendLine(toolLines.trimEnd())
        }
    }

    suspend fun executeToolCall(
        call: AgentToolCall,
        config: AgentConfig
    ): String {
        val args = runCatching { JSONObject(call.argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        val result = when (call.name) {
            "write_file" -> execWriteFile(args)
            "read_file" -> execReadFile(args)
            "list_files" -> execListFiles()
            "delete_file" -> execDeleteFile(args)
            "web_search" -> if (config.allowWebTools) execWebSearch(args) else "Web tools are disabled in Agent Hub."
            "fetch_url" -> if (config.allowWebTools) execFetchUrl(args) else "Web tools are disabled in Agent Hub."
            "github_repo" -> if (config.allowWebTools) execGitHubRepo(args) else "Web tools are disabled in Agent Hub."
            "device_status" -> if (config.allowPhoneTools) execDeviceStatus() else "Phone tools are disabled in Agent Hub."
            "clipboard_read" -> if (config.allowPhoneTools) execClipboardRead() else "Phone tools are disabled in Agent Hub."
            "clipboard_write" -> if (config.allowPhoneTools) execClipboardWrite(args) else "Phone tools are disabled in Agent Hub."
            "open_url" -> if (config.allowPhoneTools) execOpenUrl(args) else "Phone tools are disabled in Agent Hub."
            "app_notify" -> if (config.allowPhoneTools) execAppNotify(args) else "Phone tools are disabled in Agent Hub."
            else -> {
                if (call.name.startsWith("mcp:")) {
                    execRemoteMcp(call.name, args, config)
                } else {
                    "Unknown tool '${call.name}'. Available built-in tools: ${AgentSkillsCatalog.builtInTools().joinToString { it.name }}"
                }
            }
        }
        val isErr = result.startsWith("Error:")
        AgentRepository.recordToolLog(call.name, result.take(140).replace('\n', ' '), isError = isErr)
        return result
    }

    private fun execWriteFile(args: JSONObject): String {
        val path = args.optString("path").ifBlank { "index.html" }
        val content = args.optString("content", "")
        val target = resolveSafeWorkspaceFile(path)
            ?: return "Error: Invalid workspace path '$path'."
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(content, Charsets.UTF_8)
            AgentRepository.bumpWorkspaceVersion()
            val rel = target.canonicalPath
                .removePrefix(workspaceDir.canonicalPath)
                .trimStart(File.separatorChar)
                .replace(File.separatorChar, '/')
            val url = "http://127.0.0.1:$port/preview/$rel"
            "Saved '${rel}' (${content.toByteArray().size} bytes). Live URL on localhost: $url"
        }.getOrElse { "Error: Failed to write '$path': ${it.message}" }
    }

    private fun execReadFile(args: JSONObject): String {
        val path = args.optString("path").ifBlank { "index.html" }
        val target = resolveSafeWorkspaceFile(path) ?: return "Error: Invalid path '$path'."
        if (!target.exists() || !target.isFile) return "Error: File '$path' does not exist in workspace."
        val text = runCatching { target.readText(Charsets.UTF_8) }.getOrElse { return "Error: ${it.message}" }
        return if (text.length > 10_000) {
            text.take(10_000) + "\n...[truncated ${text.length - 10_000} chars]"
        } else {
            text
        }
    }

    private fun execListFiles(): String {
        val files = listWorkspaceFiles()
        if (files.isEmpty()) return "Workspace is empty. Use write_file(\"index.html\", ...) to publish a site on http://127.0.0.1:$port/preview/."
        return files.joinToString("\n") { f ->
            "- ${f.path} (${f.sizeBytes} bytes) -> ${f.previewUrl}"
        }
    }

    private fun execDeleteFile(args: JSONObject): String {
        val path = args.optString("path")
        if (path.isBlank()) return "Error: 'path' is required."
        return if (deleteWorkspaceFile(path)) {
            "Deleted '$path' from workspace."
        } else {
            "Error: File '$path' not found."
        }
    }

    private suspend fun execWebSearch(args: JSONObject): String = withContext(Dispatchers.IO) {
        val query = args.optString("query").trim()
        if (query.isBlank()) return@withContext "Error: 'query' is required."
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
                    if (abs.isNotBlank()) {
                        sb.appendLine("DuckDuckGo Instant Answer: $abs ($absUrl)")
                    }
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

    private suspend fun execFetchUrl(args: JSONObject): String = withContext(Dispatchers.IO) {
        val url = args.optString("url").trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return@withContext "Error: url must start with http:// or https://"
        }
        runCatching {
            val req = Request.Builder()
                .url(url)
                .addHeader("User-Agent", "ArchCode-Agent/1.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return@use "Error: HTTP ${resp.code} fetching $url"
                val contentType = resp.header("Content-Type").orEmpty()
                val text = if (contentType.contains("html", ignoreCase = true)) {
                    raw.replace(Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                        .replace(Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                } else {
                    raw.trim()
                }
                if (text.length > 6000) text.take(6000) + "\n...[truncated]" else text
            }
        }.getOrElse { "Error: Fetch failed: ${it.message}" }
    }

    private suspend fun execGitHubRepo(args: JSONObject): String {
        val repoSpec = args.optString("repo").trim()
            .removePrefix("https://github.com/")
            .trim('/')
        val parts = repoSpec.split("/").filter { it.isNotBlank() }
        if (parts.size < 2) return "Error: Provide repo as 'owner/repo'."
        val owner = parts[0]
        val repo = parts[1]
        val branch = args.optString("branch", "main").ifBlank { "main" }
        val path = args.optString("path", "").trim('/')

        return if (path.isBlank()) {
            val meta = githubRepo.fetchRepoMeta(owner, repo).getOrNull()
            val targetBranch = meta?.defaultBranch ?: branch
            val items = githubRepo.fetchContents(owner, repo, "", targetBranch)
                .getOrElse { return "Error: ${it.message}" }
            buildString {
                if (meta != null) {
                    appendLine("${meta.owner}/${meta.repo} (${meta.stars}★, branch: $targetBranch): ${meta.description}")
                }
                appendLine("Files:")
                items.take(40).forEach { item ->
                    appendLine("- [${item.type}] ${item.path}")
                }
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

    private fun execDeviceStatus(): String {
        val batIntent = appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val plugged = (batIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val netDesc = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Connected"
        }

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeMb = (stat.availableBytes / (1024 * 1024))
        val totalMb = (stat.totalBytes / (1024 * 1024))
        val nowStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.getDefault()).format(Date())

        return JSONObject().apply {
            put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("android_sdk", Build.VERSION.SDK_INT)
            put("android_release", Build.VERSION.RELEASE)
            put("battery_percent", pct)
            put("charging", plugged)
            put("network", netDesc)
            put("storage_free_mb", freeMb)
            put("storage_total_mb", totalMb)
            put("local_time", nowStr)
            put("localhost_url", "http://127.0.0.1:$port")
        }.toString(2)
    }

    private suspend fun execClipboardRead(): String = withMainLooper {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString().orEmpty()
        if (text.isBlank()) "Clipboard is empty." else "Clipboard text:\n$text"
    }

    private suspend fun execClipboardWrite(args: JSONObject): String {
        val text = args.optString("text", "")
        if (text.isBlank()) return "Error: 'text' is required."
        return withMainLooper {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ArchCode Agent", text))
            "Copied ${text.length} characters to Android clipboard."
        }
    }

    private fun execOpenUrl(args: JSONObject): String {
        val url = args.optString("url").trim()
        if (url.isBlank()) return "Error: 'url' is required."
        val allowed = url.startsWith("http://") || url.startsWith("https://") ||
            url.startsWith("geo:") || url.startsWith("tel:") || url.startsWith("mailto:")
        if (!allowed) return "Error: Unsupported URI scheme."
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            "Opened '$url' on your phone."
        }.getOrElse { "Error: Could not open URI: ${it.message}" }
    }

    private fun execAppNotify(args: JSONObject): String {
        val title = args.optString("title", "ArchCode Agent").ifBlank { "ArchCode Agent" }
        val message = args.optString("message", "").ifBlank { "Task completed." }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return "Notification permission not granted yet; alert text: $message"
        }
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    "archcode_agent_alerts",
                    "Agent Alerts",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val notif = NotificationCompat.Builder(appContext, "archcode_agent_alerts")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .build()
        nm.notify((System.currentTimeMillis() and 0xFFFF).toInt(), notif)
        return "Notification sent: '$title' — $message"
    }

    private suspend fun execRemoteMcp(
        compositeName: String,
        args: JSONObject,
        config: AgentConfig
    ): String {
        val parts = compositeName.removePrefix("mcp:").split(":", limit = 2)
        if (parts.size < 2) return "Error: Malformed MCP tool name '$compositeName'."
        val serverId = parts[0]
        val toolName = parts[1]
        val server = config.mcpServers.firstOrNull { it.id == serverId && it.isEnabled }
            ?: return "Error: MCP server '$serverId' is not enabled."
        return mcpClient.callTool(server, toolName, args)
            .getOrElse { "Error: MCP '${server.name}' failed: ${it.message}" }
    }

    private suspend fun <T> withMainLooper(block: () -> T): T =
        suspendCancellableCoroutine { cont ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cont.resume(block())
            } else {
                Handler(Looper.getMainLooper()).post {
                    cont.resume(block())
                }
            }
        }

    companion object {
        private val TOOL_CALL_REGEX = Regex(
            "<tool_call>\\s*(\\{[\\s\\S]*?\\})\\s*</tool_call>",
            RegexOption.IGNORE_CASE
        )

        private val moshiParser = Moshi.Builder().build()
        private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        private val mapAdapter = moshiParser.adapter<Map<String, Any?>>(mapType)

        fun parseToolCalls(modelOutput: String): List<AgentToolCall> {
            return TOOL_CALL_REGEX.findAll(modelOutput).mapNotNull { match ->
                val rawJson = match.groupValues[1].trim()
                runCatching {
                    val parsed = mapAdapter.fromJson(rawJson) ?: return@runCatching null
                    val name = (parsed["name"] as? String)?.trim().orEmpty()
                    if (name.isBlank()) null
                    else {
                        val argsVal = parsed["args"] ?: parsed["arguments"]
                        val argsStr = when (argsVal) {
                            is Map<*, *> -> {
                                @Suppress("UNCHECKED_CAST")
                                mapAdapter.toJson(argsVal as Map<String, Any?>)
                            }
                            is String -> argsVal
                            else -> "{}"
                        }
                        AgentToolCall(name = name, argsJson = argsStr)
                    }
                }.getOrNull()
            }.toList()
        }

        fun stripToolCalls(modelOutput: String): String {
            return TOOL_CALL_REGEX.replace(modelOutput, "").trim()
        }
    }
}
