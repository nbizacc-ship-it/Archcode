package com.example.data.network

import android.content.Context
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.DefaultRepoSeed
import com.example.data.local.ProviderConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RepoSyncResult(
    val providersCount: Int,
    val modelsCount: Int,
    val summary: String,
    val syncedFromGitHub: Boolean
)

class RepoProviderSyncService(context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private fun applyBuildConfigSecrets(provider: ProviderConfigEntity): ProviderConfigEntity {
        val secretKey = when (provider.id) {
            "nvidia_nim" -> BuildConfig.NVIDIA_NIM_API_KEY.trim()
            "google_aistudio" -> BuildConfig.GOOGLE_AISTUDIO_API_KEY.trim()
            "opencode_zen" -> BuildConfig.OPENCODE_API_KEY.trim()
            else -> ""
        }
        return if (provider.apiKey.isBlank() && secretKey.isNotBlank() && !secretKey.startsWith("MY_")) {
            provider.copy(apiKey = secretKey, isEnabled = true)
        } else {
            provider
        }
    }

    suspend fun ensureSeeded() {
        val count = db.providerConfigDao().count()
        if (count == 0) {
            db.providerConfigDao().upsertAll(DefaultRepoSeed.defaultProviders().map(::applyBuildConfigSecrets))
        } else {
            DefaultRepoSeed.defaultProviders().forEach { seed ->
                val existing = db.providerConfigDao().getById(seed.id)
                if (existing == null) {
                    db.providerConfigDao().upsert(applyBuildConfigSecrets(seed))
                } else {
                    val cleanedExisting = filterRetiredModels(seed.id, existing.availableModelsCsv)
                    val mergedCsv = mergeModelCsv(seed.availableModelsCsv, cleanedExisting)
                    val migratedDefault = if (isRetiredModel(seed.id, existing.defaultModelId) || existing.defaultModelId.isBlank()) {
                        seed.defaultModelId
                    } else {
                        existing.defaultModelId
                    }
                    val withSecret = applyBuildConfigSecrets(existing)
                    if (
                        withSecret.apiKey != existing.apiKey ||
                        mergedCsv != existing.availableModelsCsv ||
                        migratedDefault != existing.defaultModelId ||
                        existing.signupHint != seed.signupHint
                    ) {
                        db.providerConfigDao().upsert(
                            withSecret.copy(
                                defaultModelId = migratedDefault,
                                availableModelsCsv = mergedCsv,
                                signupHint = seed.signupHint,
                                isFreeTier = seed.isFreeTier
                            )
                        )
                    }
                }
            }
        }
        if (db.repoBookmarkDao().count() == 0) {
            db.repoBookmarkDao().upsert(DefaultRepoSeed.defaultRepoBookmark())
        }
    }

    suspend fun syncFromRepo(): RepoSyncResult = withContext(Dispatchers.IO) {
        ensureSeeded()
        val existingMap = db.providerConfigDao().getAllOnce().associateBy { it.id }
        val baseProviders = DefaultRepoSeed.defaultProviders().map { seed ->
            applyBuildConfigSecrets(mergeProviderWithSeed(seed, existingMap[seed.id]))
        }.toMutableList()

        var githubSynced = false
        var repoStars = 0

        // 1. Fetch live metadata from alishahryar1/free-claude-code
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/alishahryar1/free-claude-code")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("User-Agent", "ArchCode-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    repoStars = json.optInt("stargazers_count", 0)
                    val branch = json.optString("default_branch", "main")
                    val desc = json.optString("description", "")
                    db.repoBookmarkDao().upsert(
                        DefaultRepoSeed.defaultRepoBookmark().copy(
                            defaultBranch = branch,
                            description = desc.ifBlank { DefaultRepoSeed.defaultRepoBookmark().description },
                            lastVisitedAt = System.currentTimeMillis()
                        )
                    )
                    githubSynced = true
                }
            }
        }

        // 2. Refresh live :free models from OpenRouter public catalog (keep openrouter/free + top 40)
        runCatching {
            val req = Request.Builder()
                .url("https://openrouter.ai/api/v1/models")
                .addHeader("User-Agent", "ArchCode-Android")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                    if (data != null) {
                        val freeIds = mutableListOf("openrouter/free")
                        for (i in 0 until data.length()) {
                            val id = data.optJSONObject(i)?.optString("id").orEmpty().trim()
                            if (id.endsWith(":free") && !isRetiredModel("openrouter", id) && isChatCandidateModel(id) && id !in freeIds) {
                                freeIds.add(id)
                            }
                        }
                        if (freeIds.size > 1) {
                            val idx = baseProviders.indexOfFirst { it.id == "openrouter" }
                            if (idx >= 0) {
                                val current = baseProviders[idx]
                                val merged = mergeModelCsv(
                                    freeIds.take(40).joinToString(","),
                                    current.availableModelsCsv,
                                    maxItems = 40
                                )
                                baseProviders[idx] = current.copy(
                                    availableModelsCsv = merged,
                                    defaultModelId = ensureValidDefaultModel(current.defaultModelId, merged, "openrouter/free")
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Refresh live zero-key models from Pollinations public catalog
        runCatching {
            val idx = baseProviders.indexOfFirst { it.id == "pollinations" }
            if (idx >= 0) {
                val req = Request.Builder()
                    .url("https://text.pollinations.ai/models")
                    .addHeader("User-Agent", "ArchCode-Android")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty().trim()
                        val arr = if (body.startsWith("[")) JSONArray(body) else JSONObject(body).optJSONArray("data")
                        if (arr != null) {
                            val ids = mutableListOf<String>()
                            for (i in 0 until arr.length()) {
                                val item = arr.opt(i)
                                val id = when (item) {
                                    is JSONObject -> item.optString("name").ifBlank { item.optString("id") }.trim()
                                    is String -> item.trim()
                                    else -> ""
                                }
                                if (id.isNotEmpty() && id !in ids) ids.add(id)
                            }
                            if (ids.isNotEmpty()) {
                                val current = baseProviders[idx]
                                val merged = mergeModelCsv(ids.take(24).joinToString(","), current.availableModelsCsv, maxItems = 24)
                                baseProviders[idx] = current.copy(
                                    availableModelsCsv = merged,
                                    defaultModelId = ensureValidDefaultModel(current.defaultModelId, merged, ids.first())
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Refresh live models from OpenCode Zen public catalog (prioritizing free models)
        runCatching {
            val zenIdx = baseProviders.indexOfFirst { it.id == "opencode_zen" }
            if (zenIdx >= 0) {
                val current = baseProviders[zenIdx]
                val reqBuilder = Request.Builder()
                    .url("https://opencode.ai/zen/v1/models")
                    .addHeader("User-Agent", "ArchCode-Android")
                if (current.apiKey.isNotBlank() && current.apiKey != "zero-key") {
                    reqBuilder.addHeader("Authorization", "Bearer ${current.apiKey}")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data")
                        if (data != null) {
                            val allIds = mutableListOf<String>()
                            for (i in 0 until data.length()) {
                                val id = data.optJSONObject(i)?.optString("id").orEmpty().trim()
                                if (id.isNotEmpty() && !isRetiredModel("opencode_zen", id) && isChatCandidateModel(id)) {
                                    allIds.add(id)
                                }
                            }
                            val freeFirst = allIds.sortedByDescending { id ->
                                id.contains("free", ignoreCase = true) ||
                                    id == "big-pickle" ||
                                    id.contains("flash", ignoreCase = true)
                            }.distinct().take(24)
                            if (freeFirst.isNotEmpty()) {
                                val merged = mergeModelCsv(freeFirst.joinToString(","), current.availableModelsCsv, maxItems = 24)
                                baseProviders[zenIdx] = current.copy(
                                    availableModelsCsv = merged,
                                    defaultModelId = ensureValidDefaultModel(current.defaultModelId, merged, freeFirst.first())
                                )
                            }
                        }
                    }
                }
            }
        }

        // 5. Refresh live /models from OpenAI-compatible providers when reachable (keyed or local Ollama)
        listOf("nvidia_nim", "groq", "cerebras", "google_aistudio", "mistral", "ollama").forEach { pid ->
            runCatching {
                val idx = baseProviders.indexOfFirst { it.id == pid }
                if (idx < 0) return@runCatching
                val current = baseProviders[idx]
                val needsKey = pid != "ollama"
                if (needsKey && (current.apiKey.isBlank() || current.apiKey == "zero-key")) return@runCatching

                val url = current.baseUrl.trimEnd('/') + "/models"
                if (!isValidHttpUrl(url)) return@runCatching
                val reqBuilder = Request.Builder()
                    .url(url)
                    .addHeader("User-Agent", "ArchCode-Android")
                if (current.apiKey.isNotBlank() && current.apiKey != "zero-key") {
                    reqBuilder.addHeader("Authorization", "Bearer ${current.apiKey}")
                }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return@use
                    val liveIds = buildList {
                        for (i in 0 until data.length()) {
                            val id = data.optJSONObject(i)?.optString("id").orEmpty().trim()
                            if (id.isNotEmpty() && isChatCandidateModel(id) && !isRetiredModel(pid, id)) add(id)
                        }
                    }.distinct()
                    if (liveIds.isNotEmpty()) {
                        if (pid == "nvidia_nim") {
                            val prioritized = liveIds.sortedByDescending { id ->
                                val low = id.lowercase()
                                when {
                                    "deepseek-v4.1-flash" in low -> 100
                                    "nemotron-3.5-super-vl" in low -> 95
                                    "nemotron-3.5-lightning" in low -> 90
                                    "nemotron-3-ultra" in low -> 85
                                    "deepseek-v4" in low -> 80
                                    "qwen4" in low || "qwen3" in low -> 70
                                    "llama-3.1-70b" in low -> 65
                                    "llama-3.1-8b" in low -> 60
                                    "deepseek" in low -> 55
                                    "nemotron" in low -> 50
                                    "kimi" in low -> 45
                                    else -> 10
                                }
                            }.take(40)
                            val nextDefault = if (current.defaultModelId in prioritized) {
                                current.defaultModelId
                            } else {
                                prioritized.first()
                            }
                            baseProviders[idx] = current.copy(
                                availableModelsCsv = prioritized.joinToString(","),
                                defaultModelId = nextDefault
                            )
                        } else {
                            val limited = liveIds.take(28)
                            val merged = mergeModelCsv(limited.joinToString(","), current.availableModelsCsv, maxItems = 30)
                            baseProviders[idx] = current.copy(
                                availableModelsCsv = merged,
                                defaultModelId = ensureValidDefaultModel(current.defaultModelId, merged, limited.first())
                            )
                        }
                    }
                }
            }
        }

        // Preserve any user-created custom providers
        val customExtras = existingMap.values.filter { existing ->
            baseProviders.none { it.id == existing.id }
        }
        val finalList: List<ProviderConfigEntity> = baseProviders + customExtras
        db.providerConfigDao().upsertAll(finalList)

        val totalModels = finalList.sumOf { p ->
            p.availableModelsCsv.split(",").count { it.isNotBlank() }
        }

        val summary = if (githubSynced) {
            "Synced alishahryar1/free-claude-code (${if (repoStars > 0) "$repoStars★ · " else ""}${finalList.size} providers, $totalModels models)"
        } else {
            "Loaded curated free-model catalogs (${finalList.size} providers, $totalModels models)"
        }

        RepoSyncResult(
            providersCount = finalList.size,
            modelsCount = totalModels,
            summary = summary,
            syncedFromGitHub = githubSynced
        )
    }

    companion object {
        private val NON_CHAT_MARKERS = listOf(
            "whisper", "tts", "orpheus", "embedding", "embed-", "rerank", "guard", "safeguard",
            "imagen", "veo", "aqa", "moderation", "audio-", "lyria", "robotics", "jev-"
        )

        private val GLOBAL_RETIRED_EXACT = setOf(
            // DeepSeek retired legacy aliases
            "deepseek-chat",
            "deepseek-reasoner",
            // Mistral deprecated / retired coding & medium endpoints
            "codestral-latest",
            "codestral-2508",
            "devstral-small-2505",
            "devstral-2512",
            "devstral-latest",
            "devstral-medium-latest",
            "mistral-medium-3.5",
            "mistral-medium-3-5-26-04",
            "mistral-medium-latest",
            // Groq decommissioned
            "qwen/qwen3-32b",
            "groq/compound",
            "groq/compound-mini",
            "llama-3.2-11b-vision-preview",
            // Google retired / rerouted legacy models
            "gemini-2.5-flash",
            "gemini-2.5-pro",
            "gemini-4-argon",
            "gemini-3.1-flash-lite-preview",
            "gemma-3-27b-it",
            "gemma-3-12b-it",
            "lyria-realtime-exp",
            // OpenRouter rotated/discontinued :free IDs
            "google/gemma-3-27b-it:free",
            "deepseek/deepseek-chat-v3-0324:free",
            "mistralai/mistral-small-3.1-24b-instruct:free",
            "meta-llama/llama-3.3-70b-instruct:free",
            // OpenCode Zen rotated free entries
            "mimo-v2.5-free",
            "minimax-m2.5-free",
            "glm-4.7-free",
            "nemotron-3-ultra-free",
            "grok-code",
            // Cerebras / legacy general retired entries
            "qwen-3-32b",
            "qwen-3-235b-a22b-instruct-2507",
            "qwen-3-235b-a22b-thinking-2507",
            "qwen-3-coder-480b",
            "zai-glm-4.6",
            "zai-glm-4.7",
            // Stale 2024/2025 NIM & Ollama defaults
            "qwen/qwen2.5-coder-32b-instruct",
            "meta/llama-3.3-70b-instruct",
            "qwen2.5-coder:7b",
            "deepseek-coder-v2:16b",
            "llama3.2:3b"
        )

        private val PROVIDER_RETIRED_EXACT: Map<String, Set<String>> = mapOf(
            "cerebras" to setOf("llama-3.3-70b", "llama3.1-8b", "gemma-4-31b"),
            "nvidia_nim" to setOf(
                // Incomplete slugs that return HTTP 404 on integrate.api.nvidia.com/v1
                "nvidia/nemotron-3.5-super",
                "nvidia/nemotron-3.5-super-vl",
                "nvidia/nemotron-3.5-lightning",
                "nvidia/nemotron-3.5-bolt",
                "nvidia/nemotron-3.5-decision-8b",
                "deepseek-ai/deepseek-r1",
                "moonshotai/kimi-k2-instruct"
            )
        )

        fun isRetiredModel(providerId: String, modelId: String): Boolean {
            val lower = modelId.trim().lowercase()
            if (lower.isEmpty()) return true
            if (lower in GLOBAL_RETIRED_EXACT) return true
            if (PROVIDER_RETIRED_EXACT[providerId.lowercase()]?.contains(lower) == true) return true
            return false
        }

        fun filterRetiredModels(providerId: String, csv: String): String {
            return csv.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isRetiredModel(providerId, it) && isChatCandidateModel(it) }
                .distinct()
                .joinToString(",")
        }

        fun isChatCandidateModel(modelId: String): Boolean {
            val lower = modelId.lowercase()
            return NON_CHAT_MARKERS.none { it in lower }
        }

        fun mergeModelCsv(primaryCsv: String, fallbackCsv: String, maxItems: Int = 40): String {
            return (primaryCsv.split(',') + fallbackCsv.split(','))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
                .take(maxItems.coerceAtLeast(1))
                .joinToString(",")
        }

        internal fun isValidHttpUrl(url: String): Boolean {
            val trimmed = url.trim()
            val parsed = trimmed.toHttpUrlOrNull() ?: return false
            return parsed.scheme == "http" || parsed.scheme == "https"
        }

        internal fun ensureValidDefaultModel(
            preferredModelId: String,
            mergedCsv: String,
            fallbackModelId: String
        ): String {
            val available = mergedCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            val trimmedPreferred = preferredModelId.trim()
            if (trimmedPreferred.isNotEmpty() && trimmedPreferred in available) {
                return trimmedPreferred
            }
            val trimmedFallback = fallbackModelId.trim()
            if (trimmedFallback.isNotEmpty() && trimmedFallback in available) {
                return trimmedFallback
            }
            return available.firstOrNull() ?: trimmedFallback.ifEmpty { trimmedPreferred }
        }

        internal fun mergeProviderWithSeed(
            seed: ProviderConfigEntity,
            saved: ProviderConfigEntity?
        ): ProviderConfigEntity {
            if (saved == null) return seed
            val cleanedSaved = filterRetiredModels(seed.id, saved.availableModelsCsv)
            val mergedCsv = mergeModelCsv(seed.availableModelsCsv, cleanedSaved)
            val candidateDefault = if (isRetiredModel(seed.id, saved.defaultModelId) || saved.defaultModelId.isBlank()) {
                seed.defaultModelId
            } else {
                saved.defaultModelId
            }
            val preservedBaseUrl = saved.baseUrl.trim().takeIf { isValidHttpUrl(it) } ?: seed.baseUrl
            return seed.copy(
                name = saved.name.ifBlank { seed.name },
                shortTag = saved.shortTag.ifBlank { seed.shortTag },
                baseUrl = preservedBaseUrl,
                apiKey = saved.apiKey,
                isEnabled = saved.isEnabled,
                defaultModelId = ensureValidDefaultModel(candidateDefault, mergedCsv, seed.defaultModelId),
                mappedTier = saved.mappedTier,
                availableModelsCsv = mergedCsv
            )
        }
    }
}
