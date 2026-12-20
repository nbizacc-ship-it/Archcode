package com.example.data.network

import android.content.Context
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import com.example.data.local.DefaultRepoSeed
import com.example.data.local.ProviderConfigEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
                    val mergedCsv = mergeModelCsv(existing.availableModelsCsv, seed.availableModelsCsv)
                    val withSecret = applyBuildConfigSecrets(existing)
                    if (withSecret.apiKey != existing.apiKey || mergedCsv != existing.availableModelsCsv || existing.signupHint != seed.signupHint) {
                        db.providerConfigDao().upsert(
                            withSecret.copy(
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
            val saved = existingMap[seed.id]
            val merged = if (saved != null) {
                seed.copy(
                    apiKey = saved.apiKey,
                    isEnabled = saved.isEnabled,
                    defaultModelId = saved.defaultModelId,
                    mappedTier = saved.mappedTier,
                    availableModelsCsv = mergeModelCsv(saved.availableModelsCsv, seed.availableModelsCsv)
                )
            } else {
                seed
            }
            applyBuildConfigSecrets(merged)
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
                            if (id.endsWith(":free") && id !in freeIds) {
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
                                    defaultModelId = if (current.defaultModelId in merged.split(",")) {
                                        current.defaultModelId
                                    } else {
                                        "openrouter/free"
                                    }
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
                                baseProviders[idx] = current.copy(
                                    availableModelsCsv = mergeModelCsv(ids.take(24).joinToString(","), current.availableModelsCsv, maxItems = 24)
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
                                if (id.isNotEmpty()) allIds.add(id)
                            }
                            val freeFirst = allIds.sortedByDescending { id ->
                                id.contains("free", ignoreCase = true) ||
                                    id == "big-pickle" ||
                                    id == "grok-code" ||
                                    id.contains("flash", ignoreCase = true)
                            }.distinct().take(24)
                            if (freeFirst.isNotEmpty()) {
                                baseProviders[zenIdx] = current.copy(
                                    availableModelsCsv = mergeModelCsv(freeFirst.joinToString(","), current.availableModelsCsv, maxItems = 24),
                                    defaultModelId = if (current.defaultModelId in freeFirst) {
                                        current.defaultModelId
                                    } else {
                                        freeFirst.first()
                                    }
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
                            if (id.isNotEmpty() && isChatCandidateModel(id)) add(id)
                        }
                    }.distinct().take(28)
                    if (liveIds.isNotEmpty()) {
                        baseProviders[idx] = current.copy(
                            availableModelsCsv = mergeModelCsv(liveIds.joinToString(","), current.availableModelsCsv, maxItems = 30)
                        )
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
            "imagen", "veo", "aqa", "moderation", "audio-"
        )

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
    }
}
