package com.example.opencode

import com.example.data.local.DefaultRepoSeed
import com.example.data.local.ProviderConfigEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

object OpenCodeProviderMatrix {

    private val prettyJson = Json { prettyPrint = true }

    fun buildMigrationMatrix(
        configuredProviders: List<ProviderConfigEntity>,
        liveProviders: List<OpenCodeProviderInfo> = emptyList()
    ): List<OpenCodeProviderMigrationItem> {
        val source = if (configuredProviders.isNotEmpty()) configuredProviders else DefaultRepoSeed.defaultProviders()
        val liveById = liveProviders.associateBy { it.id.lowercase() }

        return source.map { cfg ->
            val mappedId = when (cfg.id) {
                "google_aistudio" -> "google"
                "sandbox_gemini" -> "archcode-sandbox-gemini"
                "nvidia_nim" -> "nvidia"
                "opencode_zen" -> "opencode"
                else -> cfg.id
            }
            val zeroKeyPreserved = cfg.id == "sandbox_gemini" || cfg.id == "pollinations" || cfg.id == "ollama"
            val authRequired = !zeroKeyPreserved
            val liveMatch = liveById[mappedId] ?: liveById[cfg.id]

            val compatible = cfg.apiFormat != "FIREBASE_AI"
            val hasSecret = when (cfg.id) {
                "sandbox_gemini", "pollinations", "ollama" -> false
                else -> cfg.apiKey.isNotBlank() && cfg.apiKey != "zero-key"
            }

            val note = when {
                cfg.id == "sandbox_gemini" ->
                    "Zero-key Firebase AI Logic preserved in Legacy ArchCode; requires Phase 2 localhost proxy bridge for Termux OpenCode."
                cfg.id == "pollinations" ->
                    "Zero-key OpenAI-compatible preserved (${cfg.baseUrl}); works via @ai-sdk/openai-compatible with zero secret."
                cfg.id == "ollama" ->
                    "Local zero-key Ollama preserved (${cfg.baseUrl}); compatible with @ai-sdk/openai-compatible."
                liveMatch != null ->
                    "OpenAI-compatible (${cfg.baseUrl}); live OpenCode /api/provider matched (${if (liveMatch.available) "ready" else "needs env key"})."
                else ->
                    "OpenAI-compatible (${cfg.baseUrl}); ready for Phase 2 opencode.json via {env:${envVarName(cfg.id)}} (key ${if (hasSecret) "set in ArchCode" else "not set"})."
            }

            OpenCodeProviderMigrationItem(
                id = cfg.id,
                name = cfg.name,
                category = when {
                    zeroKeyPreserved && cfg.id == "ollama" -> "LOCAL_ZERO_KEY"
                    zeroKeyPreserved -> "ZERO_KEY"
                    else -> "BYOK_FREE_TIER"
                },
                authRequired = authRequired,
                zeroKeyPreserved = zeroKeyPreserved,
                openCodeConfigCompatible = compatible,
                mappedOpenCodeId = mappedId,
                baseUrl = cfg.baseUrl,
                defaultModelId = cfg.defaultModelId,
                hasConfiguredSecretInArchCode = hasSecret,
                statusNote = note
            )
        }
    }

    /**
     * Generates a sanitized opencode.json preview mapping ArchCode's existing providers
     * using {env:...} placeholders and zero-key endpoints — never writing raw secrets.
     */
    fun buildSanitizedOpenCodeConfig(configuredProviders: List<ProviderConfigEntity>): String {
        val source = if (configuredProviders.isNotEmpty()) configuredProviders else DefaultRepoSeed.defaultProviders()
        val obj = buildJsonObject {
            put("\$schema", "https://opencode.ai/config.json")
            putJsonObject("provider") {
                source.filter { it.isEnabled && it.apiFormat != "FIREBASE_AI" }.forEach { cfg ->
                    val providerId = when (cfg.id) {
                        "google_aistudio" -> "google"
                        "nvidia_nim" -> "nvidia"
                        "opencode_zen" -> "opencode"
                        else -> cfg.id
                    }
                    putJsonObject(providerId) {
                        put("name", cfg.name)
                        put("npm", "@ai-sdk/openai-compatible")
                        putJsonObject("options") {
                            put("baseURL", cfg.baseUrl)
                            when (cfg.id) {
                                "pollinations" -> put("apiKey", "zero-key")
                                "ollama" -> put("apiKey", "ollama")
                                else -> put("apiKey", "{env:${envVarName(cfg.id)}}")
                            }
                        }
                        putJsonObject("models") {
                            cfg.availableModelsCsv.split(',')
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .ifEmpty { listOf(cfg.defaultModelId) }
                                .forEach { modelId ->
                                    putJsonObject(modelId) {
                                        put("name", modelId)
                                    }
                                }
                        }
                    }
                }
            }
        }
        return prettyJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), obj)
    }

    private fun envVarName(providerId: String): String = when (providerId) {
        "openrouter" -> "OPENROUTER_API_KEY"
        "nvidia_nim" -> "NVIDIA_API_KEY"
        "groq" -> "GROQ_API_KEY"
        "cerebras" -> "CEREBRAS_API_KEY"
        "google_aistudio" -> "GOOGLE_GENERATIVE_AI_API_API_KEY".replace("_API_API_", "_API_")
        "deepseek" -> "DEEPSEEK_API_KEY"
        "mistral" -> "MISTRAL_API_KEY"
        "opencode_zen" -> "OPENCODE_API_KEY"
        else -> "${providerId.uppercase()}_API_KEY"
    }
}
