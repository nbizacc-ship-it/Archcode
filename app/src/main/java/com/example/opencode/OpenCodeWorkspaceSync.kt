package com.example.opencode

import com.example.agent.AgentConfig
import com.example.computeruse.SafFileController
import com.example.data.local.DefaultRepoSeed
import com.example.data.local.ProviderConfigEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.File

data class OpenCodeWorkspaceSyncResult(
    val ok: Boolean,
    val detail: String,
    val filesWritten: List<String> = emptyList()
)

object OpenCodeWorkspaceSync {

    private val prettyJson = Json { prettyPrint = true }

    /**
     * Generates opencode.json bridging ArchCode's live LocalHttpProxyServer (/v1/llm)
     * plus zero-key direct fallbacks and enabled remote MCP servers — with ZERO raw API secrets on disk.
     */
    fun buildWorkspaceOpenCodeConfig(
        providers: List<ProviderConfigEntity>,
        agentConfig: AgentConfig,
        proxyPort: Int
    ): String {
        val enabledProviders = providers.filter { it.isEnabled }
            .ifEmpty { DefaultRepoSeed.defaultProviders().filter { it.isEnabled } }

        val obj = buildJsonObject {
            put("\$schema", "https://opencode.ai/config.json")
            putJsonObject("provider") {
                putJsonObject("archcode-proxy") {
                    put("name", "ArchCode Unified Zero-Key & Keyed Proxy")
                    put("npm", "@ai-sdk/openai-compatible")
                    putJsonObject("options") {
                        put("baseURL", "http://127.0.0.1:$proxyPort/v1/llm")
                        put("apiKey", "archcode-local-bridge")
                    }
                    putJsonObject("models") {
                        enabledProviders.forEach { p ->
                            val models = p.availableModelsCsv.split(',')
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .ifEmpty { listOf(p.defaultModelId) }
                            models.forEach { mId ->
                                putJsonObject("${p.id}/$mId") {
                                    put("name", "${p.shortTag}: $mId")
                                }
                            }
                        }
                    }
                }

                enabledProviders.firstOrNull { it.id == "pollinations" }?.let { pol ->
                    putJsonObject("pollinations") {
                        put("name", pol.name)
                        put("npm", "@ai-sdk/openai-compatible")
                        putJsonObject("options") {
                            put("baseURL", "https://text.pollinations.ai/openai")
                            put("apiKey", "zero-key")
                        }
                        putJsonObject("models") {
                            pol.availableModelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { m ->
                                putJsonObject(m) { put("name", "Pollinations $m") }
                            }
                        }
                    }
                }

                enabledProviders.firstOrNull { it.id == "opencode_zen" }?.let { zen ->
                    putJsonObject("opencode") {
                        put("name", zen.name)
                        put("npm", "@ai-sdk/openai-compatible")
                        putJsonObject("options") {
                            put("baseURL", zen.baseUrl)
                            put("apiKey", "{env:OPENCODE_API_KEY}")
                        }
                        putJsonObject("models") {
                            zen.availableModelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { m ->
                                putJsonObject(m) { put("name", "OpenCode Zen $m") }
                            }
                        }
                    }
                }

                enabledProviders.firstOrNull { it.id == "ollama" }?.let { olm ->
                    putJsonObject("ollama") {
                        put("name", olm.name)
                        put("npm", "@ai-sdk/openai-compatible")
                        putJsonObject("options") {
                            put("baseURL", olm.baseUrl)
                            put("apiKey", "ollama")
                        }
                        putJsonObject("models") {
                            olm.availableModelsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { m ->
                                putJsonObject(m) { put("name", "Ollama $m") }
                            }
                        }
                    }
                }
            }

            val enabledMcp = agentConfig.mcpServers.filter { it.isEnabled && it.url.startsWith("http") }
            if (enabledMcp.isNotEmpty()) {
                putJsonObject("mcp") {
                    enabledMcp.forEach { srv ->
                        putJsonObject(srv.id.ifBlank { srv.name.lowercase().replace(Regex("[^a-z0-9_-]"), "_") }) {
                            put("type", "remote")
                            put("url", srv.url)
                            put("enabled", true)
                        }
                    }
                }
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), obj)
    }

    fun buildAgentsMd(agentConfig: AgentConfig, proxyPort: Int): String = buildString {
        appendLine("# ArchCode Shared Workspace Instructions")
        appendLine()
        if (agentConfig.systemInstructions.isNotBlank()) {
            appendLine(agentConfig.systemInstructions.trim())
            appendLine()
        }
        appendLine("## Localhost Live Preview")
        appendLine("- Files created in this workspace are mirrored by ArchCode's embedded server at `http://127.0.0.1:$proxyPort/preview/`.")
        appendLine("- When creating web projects, save `index.html` cleanly and tell the user they can open `http://127.0.0.1:$proxyPort/preview/index.html`.")
        val enabledSkills = agentConfig.skills.filter { it.isEnabled }
        if (enabledSkills.isNotEmpty()) {
            appendLine()
            appendLine("## Active ArchCode Skills")
            enabledSkills.forEach { sk ->
                appendLine("- **${sk.name}**: ${sk.instructions}")
            }
        }
    }

    suspend fun syncToSharedWorkspace(
        sharedPath: String,
        safController: SafFileController?,
        providers: List<ProviderConfigEntity>,
        agentConfig: AgentConfig,
        proxyPort: Int
    ): OpenCodeWorkspaceSyncResult {
        val opencodeJson = buildWorkspaceOpenCodeConfig(providers, agentConfig, proxyPort)
        val agentsMd = buildAgentsMd(agentConfig, proxyPort)
        val written = mutableListOf<String>()

        // 1. Direct shared POSIX folder (works on Android <= 10 or Termux-accessible shared storage)
        val dir = File(sharedPath)
        val directOk = runCatching {
            if (!dir.exists()) dir.mkdirs()
            File(dir, "opencode.json").writeText(opencodeJson)
            File(dir, "AGENTS.md").writeText(agentsMd)
            written.add("$sharedPath/opencode.json")
            written.add("$sharedPath/AGENTS.md")
            true
        }.getOrDefault(false)

        // 2. SAF root fallback/mirror (Android 11+ Documents/ArchCode)
        var safOk = false
        val safRoots = runCatching { safController?.getGrantedRootsOnce().orEmpty() }.getOrDefault(emptyList())
        val targetRoot = safRoots.firstOrNull {
            it.label.contains("ArchCode", ignoreCase = true) || it.label.contains("Documents", ignoreCase = true)
        } ?: safRoots.firstOrNull()

        if (targetRoot != null && safController != null) {
            val prefix = if (targetRoot.label.endsWith("ArchCode", ignoreCase = true)) {
                "saf://${targetRoot.id}"
            } else {
                "saf://${targetRoot.id}/ArchCode"
            }
            val r1 = runCatching { safController.writeFile("$prefix/opencode.json", opencodeJson) }.getOrDefault("")
            val r2 = runCatching { safController.writeFile("$prefix/AGENTS.md", agentsMd) }.getOrDefault("")
            if (r1.contains("\"ok\": true") && r2.contains("\"ok\": true")) {
                safOk = true
                written.add("$prefix/opencode.json")
                written.add("$prefix/AGENTS.md")
            }
        }

        val ok = directOk || safOk
        val detail = when {
            directOk && safOk -> "Synced opencode.json & AGENTS.md to shared folder + SAF"
            directOk -> "Synced opencode.json & AGENTS.md to $sharedPath"
            safOk -> "Synced opencode.json & AGENTS.md via SAF (${targetRoot?.label})"
            else -> "Could not write to $sharedPath directly; grant SAF Documents/ArchCode folder to auto-sync opencode.json."
        }
        return OpenCodeWorkspaceSyncResult(ok = ok, detail = detail, filesWritten = written)
    }
}
